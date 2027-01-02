package fr.parcourses.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.model.MenuFavorite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.UUID

private const val PHOTO_RATIO = 4f / 3
private const val MAX_ZOOM = 4f

/** Échecs montrés au-dessus du carnet ou de la fiche. */
private enum class ImportFailure(
    val title: Int,
    val message: Int? = null,
) {
    NoRecipe(R.string.recipe_import_none, R.string.recipe_import_retry_photo),
    UnreadablePhoto(R.string.recipe_import_unreadable, R.string.recipe_import_check_photo),
    NoCamera(R.string.recipe_import_no_camera, R.string.recipe_import_use_library),
    RecipeNotSaved(R.string.recipe_import_save_failed, R.string.recipe_import_check_connection),
    TooManyFavorites(R.string.recipe_import_save_failed, R.string.recipe_favorite_limit),
    PhotoNotSaved(R.string.recipe_import_photo_save_failed),
}

/**
 * Import en cours (#423), gardé à travers une rotation : la lecture et l'enregistrement vont au bout même si l'écran
 * est recréé. [context] est donc celui de l'application.
 */
private class RecipePhotoImport(
    private val context: Context,
) {
    var loading by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var draft by mutableStateOf<PhotoDraft?>(null)
    var failure by mutableStateOf<ImportFailure?>(null)

    /** À signaler au carnet affiché, qui n'est plus celui de l'appui si l'écran a tourné. */
    var saved by mutableStateOf(false)

    suspend fun read(
        uri: Uri,
        temporary: File? = null,
    ) {
        loading = true
        withContext(NonCancellable) {
            try {
                val result = withContext(Dispatchers.IO) { runCatching { RecipePhotoReader.read(context, uri) } }
                draft = result.getOrNull()
                if (draft == null) {
                    val unreadable = result.exceptionOrNull() is IOException
                    failure = if (unreadable) ImportFailure.UnreadablePhoto else ImportFailure.NoRecipe
                }
            } finally {
                if (temporary?.delete() == false) Log.w("RecipePhoto", "photo temporaire non effacée")
                loading = false
            }
        }
    }

    /** Le favori d'abord, sa photo ensuite : sans elle, la recette reste enregistrée. */
    suspend fun save(
        selected: PhotoDraft,
        state: MenusState,
    ) {
        if (saving) return
        saving = true
        withContext(NonCancellable) {
            try {
                when (val outcome = state.importFavorite(selected.recipe.payload)) {
                    is RecipeImportOutcome.Saved -> {
                        val kept =
                            withContext(Dispatchers.IO) {
                                runCatching { RecipePhotoStore.save(context, outcome.id, selected.photo) }.isSuccess
                            }
                        draft = null
                        saved = true
                        if (!kept) failure = ImportFailure.PhotoNotSaved
                    }

                    RecipeImportOutcome.LimitReached -> {
                        failure = ImportFailure.TooManyFavorites
                    }

                    RecipeImportOutcome.Failed -> {
                        failure = ImportFailure.RecipeNotSaved
                    }
                }
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun RecipePhotoImportButton(
    state: MenusState,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val photoImport = retain { RecipePhotoImport(context) }
    RecipePhotoSourceMenu(
        enabled = !photoImport.loading,
        onPhoto = { uri, temporary -> scope.launch { photoImport.read(uri, temporary) } },
        onFailure = { photoImport.failure = ImportFailure.NoCamera },
    )
    if (photoImport.saved) {
        LaunchedEffect(Unit) {
            photoImport.saved = false
            onSaved()
        }
    }
    if (photoImport.loading) RecipePhotoLoading()
    photoImport.draft?.let { draft ->
        RecipePhotoDraft(
            draft,
            saving = photoImport.saving,
            change = { photoImport.draft = it },
            save = { scope.launch { photoImport.save(draft, state) } },
        )
    }
    photoImport.failure?.let { failure -> ImportFailureDialog(failure) { photoImport.failure = null } }
}

@Composable
private fun RecipePhotoSourceMenu(
    enabled: Boolean,
    onPhoto: (Uri, File?) -> Unit,
    onFailure: () -> Unit,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var capturePath by rememberSaveable { mutableStateOf<String?>(null) }
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
            val file = capturePath?.let(::File)
            capturePath = null
            if (file != null && captured) onPhoto(captureUri(context, file), file) else file?.delete()
        }
    val library =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { onPhoto(it, null) }
        }
    Box(Modifier.padding(horizontal = 16.dp)) {
        Button(onClick = { expanded = true }, enabled = enabled) { Text(stringResource(R.string.recipe_import_add)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.recipe_import_url)) }, enabled = false, onClick = {})
            DropdownMenuItem(text = { Text(stringResource(R.string.recipe_import_camera)) }, onClick = {
                expanded = false
                // Aucun appareil photo, ou dossier de capture inaccessible.
                runCatching {
                    val file = captureFile(context)
                    capturePath = file.absolutePath
                    camera.launch(captureUri(context, file))
                }.onFailure {
                    capturePath?.let { path -> File(path).delete() }
                    capturePath = null
                    onFailure()
                }
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.recipe_import_library)) }, onClick = {
                expanded = false
                library.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
        }
    }
}

private fun captureFile(context: Context): File {
    val folder = File(context.cacheDir, "recipe-capture")
    // Une capture précédente ne reste ici que si l'application a été arrêtée pendant sa lecture.
    folder.deleteRecursively()
    check(folder.isDirectory || folder.mkdirs())
    return File.createTempFile("photo-", ".jpg", folder)
}

private fun captureUri(
    context: Context,
    file: File,
): Uri = FileProvider.getUriForFile(context, "${context.packageName}.recipe-capture", file)

@Composable
private fun RecipePhotoLoading() {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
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

/** Fiche de consultation habituelle, avec la photo à recadrer en tête, « Refuser » et « Valider » en bas. */
@Composable
private fun RecipePhotoDraft(
    draft: PhotoDraft,
    saving: Boolean,
    change: (PhotoDraft?) -> Unit,
    save: () -> Unit,
) {
    var crop by rememberSaveable { mutableStateOf(false) }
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
                    RecipePhotoSheet(draft, Modifier.weight(1f)) { if (!saving) crop = true }
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { change(null) }, enabled = !saving) {
                            Text(stringResource(R.string.recipe_import_refuse))
                        }
                        Button(onClick = save, enabled = !saving) {
                            Text(stringResource(R.string.recipe_import_validate))
                        }
                    }
                }
            }
        }
    }
    if (crop) {
        RecipePhotoCrop(draft.original, close = { crop = false }) { bitmap ->
            change(draft.copy(photo = bitmap))
            crop = false
        }
    }
}

@Composable
private fun RecipePhotoSheet(
    draft: PhotoDraft,
    modifier: Modifier,
    onPhoto: () -> Unit,
) {
    val entry =
        remember(draft.recipe) {
            buildJsonObject {
                put("id", UUID.randomUUID().toString())
                draft.recipe.payload.forEach { (key, value) -> put(key, value) }
            }
        }
    Box(modifier) {
        RecipeDetail(
            entry = entry,
            mode = RecipeDetailMode.Shopping,
            store = null,
            close = {},
            importPreview = {
                Image(
                    draft.photo.asImageBitmap(),
                    stringResource(R.string.recipe_import_crop),
                    Modifier.fillMaxWidth().clickable(onClick = onPhoto),
                )
            },
        )
    }
}

@Composable
private fun ImportFailureDialog(
    failure: ImportFailure,
    close: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(failure.title)) },
        // Seul le message de la limite contient un nombre ; les autres ignorent l'argument.
        text = failure.message?.let { message -> { Text(stringResource(message, MenuFavorite.LIMIT)) } },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.recipe_import_close)) } },
    )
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
            val width = (minOf(image.width.toFloat(), image.height * PHOTO_RATIO) / zoom).toInt().coerceAtLeast(1)
            val height = (width / PHOTO_RATIO).toInt().coerceAtLeast(1)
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
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Image(
                    cropped.asImageBitmap(),
                    stringResource(R.string.recipe_import_crop_preview),
                    Modifier.fillMaxWidth(),
                )
                CropSlider(stringResource(R.string.recipe_import_zoom), zoom, 1f..MAX_ZOOM) { zoom = it }
                CropSlider(stringResource(R.string.recipe_import_horizontal), horizontal, 0f..1f) { horizontal = it }
                CropSlider(stringResource(R.string.recipe_import_vertical), vertical, 0f..1f) { vertical = it }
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

/** Libellé visible, et rattaché au curseur pour TalkBack sans être lu deux fois. */
@Composable
private fun CropSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    change: (Float) -> Unit,
) {
    Text(label, Modifier.clearAndSetSemantics {})
    Slider(value, change, Modifier.semantics { contentDescription = label }, valueRange = range)
}

/** Photo gardée sur cet appareil pour une recette importée (#423). */
@Composable
internal fun importedPhoto(recipe: RecipeView): (@Composable () -> Unit)? {
    val context = LocalContext.current
    val photo by produceState<Bitmap?>(null, recipe.entryId, recipe.isFavoriteCopy) {
        value =
            if (recipe.isFavoriteCopy) {
                withContext(Dispatchers.IO) { RecipePhotoStore.image(context, recipe.entryId) }
            } else {
                null
            }
    }
    return photo?.let { bitmap -> { Image(bitmap.asImageBitmap(), recipe.name, Modifier.fillMaxWidth()) } }
}
