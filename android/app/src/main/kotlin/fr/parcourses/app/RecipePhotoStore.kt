package fr.parcourses.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.File
import java.util.UUID

/** Photos des recettes importées (#423) : sur l’appareil seulement, hors sauvegarde, nommées d’après leur favori. */
internal object RecipePhotoStore {
    private const val MAX_SIDE = 1280f
    private const val QUALITY = 82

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
        val scale = minOf(1f, MAX_SIDE / maxOf(bitmap.width, bitmap.height))
        val bounded =
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        var written = false
        try {
            written = bounded.compress(Bitmap.CompressFormat.JPEG, QUALITY, stream)
        } finally {
            if (written) atomic.finishWrite(stream) else atomic.failWrite(stream)
        }
        check(written) { "photo non enregistrée" }
    }

    fun image(
        context: Context,
        id: String,
    ): Bitmap? = runCatching { BitmapFactory.decodeFile(file(context, id).absolutePath) }.getOrNull()

    fun remove(
        context: Context,
        id: String,
    ) {
        AtomicFile(file(context, id)).delete()
    }

    fun purge(context: Context) {
        for (directory in listOf(
            File(context.noBackupFilesDir, "recipe-photos"),
            File(context.cacheDir, "recipe-capture"),
        )) {
            check(!directory.exists() || directory.deleteRecursively())
        }
    }
}
