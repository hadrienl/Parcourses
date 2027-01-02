package fr.parcourses.app

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel
import java.io.File
import java.io.IOException

/** Recette lue et sa photo : [photo] part d'[original], puis suit le recadrage [cropArea], rouvert au même endroit. */
internal data class PhotoDraft(
    val recipe: RecipePhotoResult,
    val original: Bitmap,
    val photo: Bitmap = original,
    val cropArea: RecipePhotoCropArea? = null,
)

/** Lecture sur l'appareil (#423) : Tesseract et son modèle français embarqué, sans réseau ni télémétrie. */
internal object RecipePhotoReader {
    private const val MAX_SIDE = 3000
    private val lock = Any()

    /** Recette de la photo, ou `null` si aucune n'est reconnue ; [IOException] si la photo ne s'ouvre pas. */
    fun read(
        context: Context,
        uri: Uri,
    ): PhotoDraft? {
        val bitmap = decode(context, uri) ?: throw IOException("photo illisible")
        val modelRoot = File(context.noBackupFilesDir, "recipe-ocr")
        synchronized(lock) {
            val model = File(modelRoot, "tessdata/fra.traineddata")
            if (!model.isFile) {
                check(model.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
                val staging = File(model.parentFile, "fra.tmp")
                context.assets.open("recipe-ocr/fra.traineddata").use { input ->
                    staging.outputStream().use { output -> input.copyTo(output) }
                }
                check(staging.renameTo(model))
            }
        }
        val engine = TessBaseAPI()
        val recipe =
            try {
                check(engine.init(modelRoot.absolutePath, "fra", TessBaseAPI.OEM_LSTM_ONLY))
                engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                // Seuil de Sauvola : une page courbe ou mal éclairée garde ses mots près de la reliure.
                check(engine.setVariable("thresholding_method", "2")) { "seuil de Tesseract refusé" }
                engine.setImage(bitmap)
                // La reconnaissance se fait ici ; l'itérateur rend ensuite les mots et leurs cadres.
                engine.getUTF8Text()
                RecipePhotoResult.parse(RecipePhotoWords.lines(words(engine)))
            } finally {
                engine.recycle()
            }
        return recipe?.let { PhotoDraft(it, bitmap) }
    }

    private fun words(engine: TessBaseAPI): List<RecipePhotoWord> {
        val page = engine.resultIterator ?: return emptyList()
        val words = mutableListOf<RecipePhotoWord>()
        try {
            page.begin()
            do {
                val box = page.getBoundingRect(PageIteratorLevel.RIL_WORD)
                val text = page.getUTF8Text(PageIteratorLevel.RIL_WORD).orEmpty()
                val opensLine = page.isAtBeginningOf(PageIteratorLevel.RIL_TEXTLINE)
                val confidence = page.confidence(PageIteratorLevel.RIL_WORD)
                words += RecipePhotoWord(text, box.left, box.top, box.right, box.bottom, opensLine, confidence)
            } while (page.next(PageIteratorLevel.RIL_WORD))
        } finally {
            page.delete()
        }
        return words
    }

    private fun decode(
        context: Context,
        uri: Uri,
    ): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Réduction au plus juste : un échantillonnage entier ramènerait une photo de 4032 px à 2016.
                val side = maxOf(info.size.width, info.size.height)
                if (side > MAX_SIDE) {
                    decoder.setTargetSize(info.size.width * MAX_SIDE / side, info.size.height * MAX_SIDE / side)
                }
            }
        } else {
            decodeLegacy(context.contentResolver, uri)
        }

    /** Avant Android 9, l'orientation de la photo est à appliquer soi-même. */
    private fun decodeLegacy(
        resolver: ContentResolver,
        uri: Uri,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options =
            BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        val exif = resolver.openInputStream(uri)?.use { stream -> runCatching { ExifInterface(stream) }.getOrNull() }
        val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }?.let {
            Bitmap.createBitmap(it, 0, 0, it.width, it.height, upright(orientation), true)
        }
    }

    private fun sampleSize(
        width: Int,
        height: Int,
    ) = ((maxOf(width, height) + MAX_SIDE - 1) / MAX_SIDE).coerceAtLeast(1)

    private fun upright(orientation: Int?): Matrix {
        val mirrored =
            orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL ||
                orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val degrees =
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f
                ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSVERSE -> 90f
                ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSPOSE -> 270f
                else -> 0f
            }
        return Matrix().apply {
            if (mirrored) postScale(-1f, 1f)
            postRotate(degrees)
        }
    }
}
