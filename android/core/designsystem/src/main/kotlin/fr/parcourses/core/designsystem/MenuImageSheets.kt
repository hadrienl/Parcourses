package fr.parcourses.core.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.designsystem.MenuImageCache.Variant
import fr.parcourses.core.model.MenuImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Photos de recette agrandies (#182) : feuille au-dessus de la recette, qui garde sa place dessous.

/** Photo agrandie, avec sa légende et sa provenance. [initial] : celle déjà à l'écran. Même nom qu'iOS. */
@Composable
internal fun MenuImageEnlargement(
    photo: MenuImage,
    label: String,
    initial: ImageBitmap,
    onDismiss: () -> Unit,
) = PhotoSheet("Photo", onDismiss) {
    EnlargedPhoto(initial, photo.spoken(label), photo.caption ?: label, photo.creditText)
}

/**
 * Photo de l'ingrédient [name] agrandie : la grande, sinon la vignette, sinon la photo standard. Ouverte par l'appui
 * long ou l'action TalkBack de sa ligne. Même nom qu'iOS.
 */
@Composable
internal fun IngredientPhotoViewer(
    name: String,
    photo: MenuImage,
    onDismiss: () -> Unit,
) = PhotoSheet(name, onDismiss) {
    val pixels = LocalResources.current.displayMetrics.widthPixels
    val full by rememberMenuImage(photo, Variant.Full, pixels)
    val thumb by rememberMenuImage(photo, Variant.Thumb, pixels)
    val context = LocalContext.current
    val standard by produceState<StandardPhotoResult?>(null, name) {
        value =
            withContext(Dispatchers.Default) {
                val key = StandardPhotos.key(name)
                StandardPhotoResult(key?.let { StandardPhotoLoader.image(context, it, StandardPhotos.PIXEL_SIDE) })
            }
    }
    // La vignette attend l'échec de la grande : une image floue remplacée aussitôt gênerait plus qu'elle n'aide.
    val private = listOf(full, thumb).firstOrNull { it !is MenuImageState.Failed }
    val fallback = standard
    when {
        private is MenuImageState.Loaded -> {
            EnlargedPhoto(private.image, photo.spoken(name), photo.caption ?: name, photo.creditText)
        }

        private != null || fallback == null -> {
            CircularProgressIndicator()
        }

        fallback.image != null -> {
            EnlargedPhoto(fallback.image, "Photo : $name", name, "Illustration Parcourses")
        }

        else -> {
            Text("Photo indisponible", style = Kitchen.Type.body, color = Kitchen.colors.ink)
        }
    }
}

private class StandardPhotoResult(
    val image: ImageBitmap?,
)

@Composable
private fun EnlargedPhoto(
    image: ImageBitmap,
    spoken: String,
    caption: String,
    credit: String,
) {
    Image(
        bitmap = image,
        contentDescription = spoken,
        modifier = Modifier.fillMaxWidth(),
        contentScale = ContentScale.FillWidth,
    )
    Text(caption, style = Kitchen.Type.body, color = Kitchen.colors.ink)
    if (credit.isNotBlank()) Text(credit, style = Kitchen.Type.meta, color = Kitchen.colors.inkMuted)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) = MarketModal {
    // Compte fermé ou accès perdu : la photo ne reste pas à l'écran.
    val generation = LocalMenuImages.current?.generation
    val opened = remember { generation }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(generation) { if (generation != opened) dismiss() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Kitchen.colors.canvas,
        modifier = Modifier.testTag(TAG_PHOTO_SHEET),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = TicketDimens.spaceM, end = TicketDimens.spaceXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = Kitchen.colors.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Fermer") }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(TicketDimens.spaceM),
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
            horizontalAlignment = Alignment.Start,
        ) { content() }
    }
}

/** Ce que la ligne d'un ingrédient illustré ajoute : son appui long et ses actions TalkBack ; rien sans photo. */
class IngredientPhotoActions(
    val onLongClick: (() -> Unit)?,
    val custom: List<CustomAccessibilityAction>,
)

/**
 * Enveloppe de la ligne de l'ingrédient [name] (#182) : avec une photo du contrat, « Agrandir la photo » au menu de
 * l'appui long et dans les actions TalkBack, comme sur iOS. Sans photo, la ligne ne change pas.
 */
@Composable
fun IngredientPhotoMenu(
    name: String,
    photo: MenuImage?,
    row: @Composable (IngredientPhotoActions) -> Unit,
) {
    if (photo == null) {
        row(IngredientPhotoActions(null, emptyList()))
        return
    }
    var menu by remember { mutableStateOf(false) }
    var enlarged by rememberSaveable(photo.identifier) { mutableStateOf(false) }
    Box {
        row(
            IngredientPhotoActions(
                onLongClick = { menu = true },
                custom =
                    listOf(
                        CustomAccessibilityAction(ENLARGE) {
                            enlarged = true
                            true
                        },
                    ),
            ),
        )
        MarketModal {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(ENLARGE) },
                    leadingIcon = { Icon(KitchenIcons.enlarge, contentDescription = null) },
                    onClick = {
                        menu = false
                        enlarged = true
                    },
                )
            }
        }
    }
    if (enlarged) IngredientPhotoViewer(name, photo) { enlarged = false }
}

/** Appui long d'une ligne sans autre action (recette en lecture seule), avec le même retour haptique qu'un bouton. */
@Composable
fun Modifier.photoLongPress(onLongClick: (() -> Unit)?): Modifier {
    if (onLongClick == null) return this
    val haptics = LocalHapticFeedback.current
    val action by rememberUpdatedState(onLongClick)
    return pointerInput(Unit) {
        detectTapGestures(
            onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                action()
            },
        )
    }
}

private const val ENLARGE = "Agrandir la photo"
const val TAG_PHOTO_SHEET = "photoSheet"
