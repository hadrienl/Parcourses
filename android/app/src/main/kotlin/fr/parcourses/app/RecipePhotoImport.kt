package fr.parcourses.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.googlecode.tesseract.android.TessBaseAPI
import fr.parcourses.core.designsystem.KitchenTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

private data class PhotoDraft(
    val recipe: RecipePhotoResult,
    val original: Bitmap,
    val photo: Bitmap = original,
)

private object RecipePhotoReader {
    private val lock = Any()

    fun read(
        context: Context,
        uri: Uri,
    ): PhotoDraft? {
        val bitmap = decode(context, uri) ?: return null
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
                engine.setImage(bitmap)
                RecipePhotoResult.parse(engine.getUTF8Text().orEmpty())
            } finally {
                engine.recycle()
            }
        return recipe?.let { PhotoDraft(it, bitmap) }
    }

    private fun decode(
        context: Context,
        uri: Uri,
    ): Bitmap? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(((maxOf(info.size.width, info.size.height) + 2999) / 3000).coerceAtLeast(1))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = ((maxOf(bounds.outWidth, bounds.outHeight) + 2999) / 3000).coerceAtLeast(1)
            }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val exif = resolver.openInputStream(uri)?.use { stream -> runCatching { ExifInterface(stream) }.getOrNull() }
        val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val matrix =
            Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
                        postScale(-1f, 1f)
                    }

                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                        postScale(1f, -1f)
                    }

                    ExifInterface.ORIENTATION_ROTATE_180 -> {
                        postRotate(180f)
                    }

                    ExifInterface.ORIENTATION_ROTATE_90 -> {
                        postRotate(90f)
                    }

                    ExifInterface.ORIENTATION_ROTATE_270 -> {
                        postRotate(270f)
                    }

                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        postScale(-1f, 1f)
                        postRotate(270f)
                    }

                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        postScale(-1f, 1f)
                        postRotate(90f)
                    }
                }
            }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}

internal object RecipePhotoStore {
    private fun file(
        context: Context,
        id: String,
    ): File = File(File(context.noBackupFilesDir, "recipe-photos"), UUID.fromString(id).toString() + ".jpg")

    fun save(
        context: Context,
        id: String,
        bitmap: Bitmap,
    ) {
        val file = file(context, id)
        check(file.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
        val scale = minOf(1f, 1280f / maxOf(bitmap.width, bitmap.height))
        val bounded =
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        val atomic = android.util.AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            check(bounded.compress(Bitmap.CompressFormat.JPEG, 82, stream))
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    fun image(
        context: Context,
        id: String,
    ): Bitmap? = runCatching { android.graphics.BitmapFactory.decodeFile(file(context, id).absolutePath) }.getOrNull()

    fun purge(context: Context) {
        for (directory in listOf(
            File(context.noBackupFilesDir, "recipe-photos"),
            File(context.cacheDir, "recipe-capture"),
        )) {
            check(!directory.exists() || directory.deleteRecursively())
        }
    }
}

@Composable
internal fun RecipePhotoImportButton(
    state: MenusState,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var capturePath by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var saveFailure by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<PhotoDraft?>(null) }
    var crop by remember { mutableStateOf(false) }

    fun read(
        uri: Uri,
        temporary: File? = null,
    ) {
        loading = true
        scope.launch {
            try {
                draft = withContext(Dispatchers.IO) { RecipePhotoReader.read(context, uri) }
                failure = draft == null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure = true
            } finally {
                temporary?.delete()
                loading = false
            }
        }
    }

    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
            val file = capturePath?.let(::File)
            capturePath = null
            if (file != null && captured) {
                read(FileProvider.getUriForFile(context, "${context.packageName}.recipe-capture", file), file)
            } else {
                file?.delete()
            }
        }
    val library =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { read(it) }
        }
    Box(Modifier.padding(horizontal = 16.dp)) {
        Button(onClick = { expanded = true }, enabled = !loading) { Text(stringResource(R.string.recipe_import_add)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.recipe_import_url)) }, enabled = false, onClick = {})
            DropdownMenuItem(text = { Text(stringResource(R.string.recipe_import_camera)) }, onClick = {
                expanded = false
                try {
                    val folder = File(context.cacheDir, "recipe-capture")
                    check(folder.isDirectory || folder.mkdirs())
                    val file = File.createTempFile("photo-", ".jpg", folder)
                    capturePath = file.absolutePath
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.recipe-capture", file))
                } catch (_: Exception) {
                    capturePath?.let { File(it).delete() }
                    capturePath = null
                    failure = true
                }
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.recipe_import_library)) }, onClick = {
                expanded = false
                library.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
        }
    }
    if (loading) {
        Dialog(onDismissRequest = {
        }, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Surface(shape = MaterialTheme.shapes.large) {
                Row(
                    Modifier.padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.recipe_import_loading))
                }
            }
        }
    }
    if (failure) {
        AlertDialog(
            onDismissRequest = { failure = false },
            title = { Text(stringResource(R.string.recipe_import_none)) },
            text = { Text(stringResource(R.string.recipe_import_retry_photo)) },
            confirmButton = {
                TextButton(
                    onClick = { failure = false },
                ) { Text(stringResource(R.string.recipe_import_close)) }
            },
        )
    }

    draft?.let { selected ->
        val entry =
            remember(selected.recipe) {
                buildJsonObject {
                    put("id", UUID.randomUUID().toString())
                    selected.recipe.payload.forEach { (key, value) -> put(key, value) }
                }
            }
        Dialog(
            onDismissRequest = {},
            properties =
                DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                ),
        ) {
            KitchenTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        Box(Modifier.weight(1f)) {
                            RecipeDetail(
                                entry = entry,
                                mode = RecipeDetailMode.Shopping,
                                store = null,
                                close = {},
                                importPreview = {
                                    Image(
                                        selected.photo.asImageBitmap(),
                                        stringResource(R.string.recipe_import_crop),
                                        Modifier.fillMaxWidth().clickable(enabled = !saving) { crop = true },
                                    )
                                },
                            )
                        }
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { draft = null }, enabled = !saving) {
                                Text(stringResource(R.string.recipe_import_refuse))
                            }
                            Button(
                                enabled = !saving,
                                onClick = {
                                    saving = true
                                    scope.launch {
                                        try {
                                            val id = state.importFavorite(selected.recipe.payload)
                                            if (id == null) {
                                                saveFailure = true
                                            } else {
                                                val kept =
                                                    withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            RecipePhotoStore.save(
                                                                context,
                                                                id,
                                                                selected.photo,
                                                            )
                                                        }.isSuccess
                                                    }
                                                if (!kept) {
                                                    saveFailure = true
                                                } else {
                                                    draft = null
                                                    onSaved()
                                                }
                                            }
                                        } finally {
                                            saving = false
                                        }
                                    }
                                },
                            ) { Text(stringResource(R.string.recipe_import_validate)) }
                        }
                    }
                }
            }
        }
        if (crop) {
            RecipePhotoCrop(selected.original, close = { crop = false }) { bitmap ->
                draft = selected.copy(photo = bitmap)
                crop = false
            }
        }
    }
    if (saveFailure) {
        AlertDialog(
            onDismissRequest = { saveFailure = false },
            title = { Text(stringResource(R.string.recipe_import_save_failed)) },
            confirmButton = {
                TextButton(onClick = { saveFailure = false }) { Text(stringResource(R.string.recipe_import_close)) }
            },
        )
    }
}

@Composable
private fun RecipePhotoCrop(
    image: Bitmap,
    close: () -> Unit,
    apply: (Bitmap) -> Unit,
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var horizontal by remember { mutableFloatStateOf(.5f) }
    var vertical by remember { mutableFloatStateOf(.5f) }
    val cropped =
        remember(image, zoom, horizontal, vertical) {
            val width = (minOf(image.width.toFloat(), image.height * 4f / 3) / zoom).toInt().coerceAtLeast(1)
            val height = (width * .75f).toInt().coerceAtLeast(1)
            Bitmap.createBitmap(
                image,
                ((image.width - width) * horizontal).toInt(),
                ((image.height - height) * vertical).toInt(),
                width,
                height,
            )
        }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.recipe_import_crop)) },
        text = {
            Column {
                Image(
                    cropped.asImageBitmap(),
                    stringResource(R.string.recipe_import_crop_preview),
                    Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.recipe_import_zoom))
                Slider(zoom, { zoom = it }, valueRange = 1f..4f)
                Text(stringResource(R.string.recipe_import_horizontal))
                Slider(horizontal, { horizontal = it })
                Text(stringResource(R.string.recipe_import_vertical))
                Slider(vertical, { vertical = it })
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.recipe_import_cancel)) } },
        confirmButton = {
            TextButton(
                onClick = { apply(cropped) },
            ) { Text(stringResource(R.string.recipe_import_apply)) }
        },
    )
}
