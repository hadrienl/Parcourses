package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.DishPhoto
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.IngredientPhoto
import fr.parcourses.core.designsystem.IngredientPhotoActions
import fr.parcourses.core.designsystem.IngredientPhotoMenu
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenButtonRow
import fr.parcourses.core.designsystem.KitchenCheck
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.MenuImageView
import fr.parcourses.core.designsystem.ProgressRing
import fr.parcourses.core.designsystem.StepNumber
import fr.parcourses.core.designsystem.StepPhase
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.floatingBarInsets
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.model.MenuImage
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.model.TimeChip
import fr.parcourses.core.model.chips

// Recette en cuisine au style Marché (#202, lot 3 ; Android #226) : en-tête, sections, lignes et barre d'étape. Sans
// état : l'app garde les coches, les minuteurs et l'écran allumé.

/**
 * En-tête de recette : photo du plat ([image], #182), titre, puces de temps et de parts. Sans photo du plat, un bandeau
 * composé des ingrédients, et la légende le dit ; en grand texte, ni bandeau ni légende, les ingrédients remontent sous
 * le titre. Même nom qu'iOS.
 */
@Composable
fun RecipeHeader(
    name: String,
    photos: List<DishPhoto>,
    times: RecipeTimes,
    servings: Double?,
    modifier: Modifier = Modifier,
    image: MenuImage? = null,
    localPhoto: (@Composable () -> Unit)? = null,
) {
    val colors = Kitchen.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS)) {
        when {
            localPhoto != null -> localPhoto()
            image != null -> MenuImageView(image, name) { IngredientsBand(photos) }
            else -> IngredientsBand(photos)
        }
        Text(name, style = Kitchen.Type.recipeTitle, color = colors.ink, modifier = Modifier.semantics { heading() })
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            times.chips().forEach { RecipeChip(it.text, it.spoken, it.kind.icon(), it.emphasized) }
            val portions =
                if (servings == null) "Quantités pour une personne · parts à préciser" else DishMeta.servings(servings)
            RecipeChip(portions, portions, KitchenIcons.servings)
        }
    }
}

/** Bandeau composé des ingrédients, quand la photo du plat manque ; masqué en grand texte. */
@Composable
private fun IngredientsBand(photos: List<DishPhoto>) {
    if (isLargeText()) return
    val colors = Kitchen.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Kitchen.Radius.card))
            .background(if (Kitchen.isDark) colors.band else colors.photoBackdrop)
            .padding(TicketDimens.spaceS),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        DishThumbnail(photos, Kitchen.Metrics.recipeHeader, announces = true)
        if (photos.isNotEmpty()) {
            Text(
                "Ingrédients principaux",
                style = Kitchen.Type.chip.copy(fontWeight = FontWeight.Normal),
                color = colors.inkMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Icône d'une puce de temps, celle d'iOS (`TimeChip.systemImage`). */
@Composable
private fun TimeChip.Kind.icon(): Painter =
    when (this) {
        TimeChip.Kind.Total -> KitchenIcons.table
        TimeChip.Kind.Preparation -> KitchenIcons.preparation
        TimeChip.Kind.Cooking -> KitchenIcons.cooking
        TimeChip.Kind.Waiting -> KitchenIcons.waiting
        TimeChip.Kind.StartAhead -> KitchenIcons.startAhead
    }

/** Puce à contour, icône décorative : la capsule entière est lue en toutes lettres ([spoken]). */
@Composable
private fun RecipeChip(
    text: String,
    spoken: String,
    icon: Painter,
    emphasized: Boolean = false,
) {
    val colors = Kitchen.colors
    val ink = if (emphasized) colors.onSaffronContainer else colors.ink
    Row(
        Modifier
            .background(if (emphasized) colors.saffronContainer else colors.card, CircleShape)
            .border(1.dp, colors.outline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Taille du texte de la puce : l'icône grandit avec lui.
        val size =
            with(LocalDensity.current) {
                Kitchen.Type.chip.fontSize
                    .toDp()
            }
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(size))
        Text(text, style = Kitchen.Type.chip, color = ink)
    }
}

/** Titre de section avec son anneau et « 2 sur 7 » ; [spoken] est lu à leur place. Grand texte : compte dessous. */
@Composable
fun RecipeSectionTitle(
    title: String,
    done: Int,
    total: Int,
    spoken: String,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    FlowRow(
        modifier
            .fillMaxWidth()
            .padding(top = TicketDimens.spaceM, bottom = TicketDimens.spaceXs)
            .clearAndSetSemantics {
                heading()
                contentDescription = spoken
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = Kitchen.Type.sectionTitle, color = colors.ink)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProgressRing(done, total)
            Text(
                "$done sur $total",
                style = Kitchen.Type.meta.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkMuted,
            )
        }
    }
}

/** Place d'une ligne dans la carte de sa section : coins arrondis aux extrémités seulement. */
data class RecipeRowPlace(
    val first: Boolean,
    val last: Boolean,
) {
    companion object {
        fun of(
            index: Int,
            count: Int,
        ) = RecipeRowPlace(index == 0, index == count - 1)
    }
}

@Composable
private fun Modifier.recipeRow(place: RecipeRowPlace): Modifier =
    fillMaxWidth()
        .clip(cardSegment(place.first, place.last))
        .background(Kitchen.colors.card)

/**
 * Ingrédient à cocher : toute la ligne est la case (48 dp au moins). Grand texte : la quantité passe sous le nom.
 * [spoken] : nom et quantité en toutes lettres. [image] : photo donnée par la recette (#182), à agrandir par l'appui
 * long.
 */
@Composable
fun CookingIngredientRow(
    name: String,
    quantity: String,
    spoken: String,
    checked: Boolean,
    place: RecipeRowPlace,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    image: MenuImage? = null,
) = IngredientPhotoMenu(name, image) { photo ->
    val colors = Kitchen.colors
    val color = if (checked) colors.inkMuted else colors.ink
    val row =
        Modifier
            .recipeRow(place)
            .then(modifier)
            .ingredientToggle(checked, onToggle, photo)
            .heightIn(min = TicketDimens.touchMin)
            .padding(horizontal = TicketDimens.spaceS, vertical = TicketDimens.spaceXs)
            .spokenRow(spoken)
    // Case puis vignette du produit (#182), atténuée une fois l'ingrédient coché.
    val mark = @Composable {
        KitchenCheck(checked)
        IngredientPhoto(name, image, colors.inkMuted, dimmed = checked)
    }
    val text = @Composable { textModifier: Modifier ->
        FlowRow(
            textModifier.clearAndSetSemantics {},
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                name,
                style = Kitchen.Type.body,
                color = color,
                textDecoration = if (checked) TextDecoration.LineThrough else null,
                modifier = Modifier.padding(end = TicketDimens.spaceXs),
            )
            Text(quantity, style = Kitchen.Type.body.copy(fontWeight = FontWeight.SemiBold), color = color)
        }
    }
    val gap = Arrangement.spacedBy(TicketDimens.spaceS)
    if (isLargeText()) {
        // Texte agrandi : case et vignette restent côte à côte, au-dessus du nom, qui garde toute la largeur (iOS).
        Column(row, verticalArrangement = gap) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) { mark() }
            text(Modifier.fillMaxWidth())
        }
    } else {
        Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
            mark()
            text(Modifier.weight(1f))
        }
    }
}

/** Case de la ligne ; avec une photo à agrandir, `toggleable` laisse la place à une case qui accepte l'appui long. */
private fun Modifier.ingredientToggle(
    checked: Boolean,
    onToggle: () -> Unit,
    photo: IngredientPhotoActions,
) = if (photo.onLongClick == null) {
    toggleable(checked, role = Role.Checkbox, onValueChange = { onToggle() })
} else {
    combinedClickable(
        role = Role.Checkbox,
        onLongClickLabel = "Agrandir la photo",
        onLongClick = photo.onLongClick,
        hapticFeedbackEnabled = true,
        onClick = onToggle,
    ).semantics {
        toggleableState = ToggleableState(checked)
        customActions = photo.custom
    }
}

/**
 * Libellé de la ligne, sans toucher à l'état de la case. Les textes, eux, sont masqués : annoncée d'elle-même
 * (`liveRegion`), la ligne se lirait deux fois, libellé puis textes.
 */
private fun Modifier.spokenRow(spoken: String) = semantics(mergeDescendants = true) { contentDescription = spoken }

/**
 * Étape à cocher : numéro rond, « En cours » et fond `accentContainer` pour l'étape en cours. Une étape faite passe en
 * texte secondaire, pas barrée : on relit parfois l'étape d'avant.
 *
 * [photo] (#182) puis [below], barre du minuteur (#229) : sous le texte et hors de la case, ils se lisent et se
 * touchent à part. [photo] porte ses marges, pour ne rien laisser quand elle ne se lit pas.
 */
@Composable
fun CookingStepRow(
    number: Int,
    total: Int,
    text: String,
    phase: StepPhase,
    place: RecipeRowPlace,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    photo: (@Composable () -> Unit)? = null,
    below: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = Kitchen.colors
    val current = phase == StepPhase.Current
    val spoken = "Étape $number sur $total${if (current) ", en cours" else ""}. $text"
    Column(Modifier.recipeRow(place).padding(STEP_INSET)) {
        val shape = RoundedCornerShape(CURRENT_RADIUS)
        Row(
            modifier
                .fillMaxWidth()
                .clip(shape)
                .then(
                    if (current) {
                        Modifier.background(colors.accentContainer).border(1.5.dp, colors.accent, shape)
                    } else {
                        Modifier
                    },
                ).toggleable(phase == StepPhase.Done, role = Role.Checkbox, onValueChange = { onToggle() })
                .heightIn(min = TicketDimens.touchMin)
                .padding(TicketDimens.spaceXs)
                .spokenRow(spoken),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        ) {
            StepNumber(number, phase)
            Column(
                Modifier
                    .weight(1f)
                    .padding(top = 4.dp)
                    .clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (current) Text("EN COURS", style = Kitchen.Type.kicker, color = colors.onAccentContainer)
                Text(
                    text,
                    style = if (current) Kitchen.Type.body.copy(fontWeight = FontWeight.Medium) else Kitchen.Type.body,
                    color =
                        when (phase) {
                            StepPhase.Done -> colors.inkMuted
                            StepPhase.Current -> colors.onAccentContainer
                            StepPhase.Upcoming -> colors.ink
                        },
                )
            }
        }
        photo?.invoke()
        below?.let { content ->
            Row(Modifier.padding(horizontal = TicketDimens.spaceXs)) {
                // Sous le texte : aligné après le numéro, sauf en grand texte où toute la largeur sert.
                if (!isLargeText()) Spacer(Modifier.width(Kitchen.Metrics.stepNumber + TicketDimens.spaceS))
                Column(Modifier.weight(1f).padding(bottom = TicketDimens.spaceXs), content = content)
            }
        }
    }
}

private val CURRENT_RADIUS = 16.dp
private val STEP_INSET = 4.dp

/**
 * Barre basse en cuisine : « Précédente » décoche la dernière étape faite ([last], à partir de 0), « Étape faite »
 * coche l'étape en cours ([current]).
 */
@Composable
fun RecipeStepBar(
    last: Int?,
    current: Int?,
    onToggle: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(floatingBarInsets)
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
    ) {
        KitchenButtonRow {
            KitchenButton(
                "Précédente",
                onClick = { last?.let(onToggle) },
                kind = KitchenButtonKind.Tonal,
                enabled = last != null,
                modifier =
                    Modifier.testTag(TAG_PREVIOUS_STEP).semantics {
                        contentDescription = "Étape précédente"
                        if (last != null) onClick("Décocher l'étape ${last + 1}", null)
                    },
            )
            KitchenButton(
                "Étape faite",
                onClick = { current?.let(onToggle) },
                enabled = current != null,
                modifier =
                    Modifier.testTag(TAG_STEP_DONE).semantics {
                        if (current != null) onClick("Cocher l'étape ${current + 1}", null)
                    },
            )
        }
    }
}

internal const val TAG_PREVIOUS_STEP = "recipePreviousStep"
internal const val TAG_STEP_DONE = "recipeStepDone"
