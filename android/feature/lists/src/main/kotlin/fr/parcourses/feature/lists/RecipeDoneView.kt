package fr.parcourses.feature.lists

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.RecipeDuration

// Fin de recette (`kitchen.motion.recipeDone`) : ressort de 700 ms, ou fondu de 150 ms sans animations.
private const val START_SCALE = 0.6f
private const val DAMPING = 0.7f
private const val FADE_MILLIS = 150
private const val HOUR = 60

/**
 * Fin de recette, qui récompense : illustration, « Recette terminée », « Bon appétit ! », bilan (ingrédients, étapes,
 * minutes). Seule l'illustration est animée. Le titre est annoncé quand il apparaît. Même nom qu'iOS.
 */
@Composable
fun RecipeDoneView(
    checkedIngredients: Int,
    ingredients: Int,
    steps: Int,
    minutes: Int?,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier.fillMaxWidth().padding(top = TicketDimens.spaceL),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        DoneIllustration()
        Text(
            "Recette terminée",
            style = Kitchen.Type.screenTitle,
            color = colors.ink,
            textAlign = TextAlign.Center,
            modifier =
                Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
        )
        Text("Bon appétit !", style = Kitchen.Type.dishName, color = colors.accent)
        val tiles: @Composable (Modifier) -> Unit = { tile ->
            // Libellés lus en toutes lettres : « 7/7 » se lirait comme une fraction.
            DoneTile(
                "$checkedIngredients/$ingredients",
                if (ingredients > 1) "ingrédients" else "ingrédient",
                "Ingrédients cochés : $checkedIngredients sur $ingredients",
                tile,
            )
            DoneTile("$steps/$steps", if (steps > 1) "étapes" else "étape", "Étapes faites : $steps sur $steps", tile)
            if (minutes != null) {
                val caption =
                    when {
                        minutes >= HOUR -> "de cuisine"
                        minutes > 1 -> "minutes"
                        else -> "minute"
                    }
                DoneTile(
                    if (minutes >= HOUR) RecipeDuration.text(minutes) else minutes.toString(),
                    caption,
                    "${RecipeDuration.spoken(minutes)} de cuisine",
                    tile,
                )
            }
        }
        if (isLargeText()) {
            Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) { tiles(Modifier.fillMaxWidth()) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) { tiles(Modifier.weight(1f)) }
        }
        Text(
            "Les coches restent jusqu'à « Recommencer ».",
            style = Kitchen.Type.chip.copy(fontWeight = FontWeight.Normal),
            color = colors.inkMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DoneIllustration() {
    val reduced = Ticket.accessibility.reducedMotion
    // Gardé au défilement et à la rotation : la récompense ne se rejoue pas.
    var shown by rememberSaveable { mutableStateOf(false) }
    val arrival = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(Unit) {
        shown = true
        arrival.animateTo(1f, if (reduced) tween(FADE_MILLIS) else spring(DAMPING, Spring.StiffnessLow / 2))
    }
    KitchenIllustration(
        KitchenIllustrations.RecipeDone,
        Modifier.widthIn(max = Kitchen.Metrics.recipeDone).graphicsLayer {
            val scale = if (reduced) 1f else START_SCALE + (1f - START_SCALE) * arrival.value
            scaleX = scale
            scaleY = scale
            alpha = arrival.value.coerceIn(0f, 1f)
        },
    )
}

@Composable
private fun DoneTile(
    value: String,
    caption: String,
    spoken: String,
    modifier: Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier
            .background(colors.herbContainer, RoundedCornerShape(Kitchen.Radius.photo))
            .padding(horizontal = 4.dp, vertical = TicketDimens.spaceXs)
            .clearAndSetSemantics { contentDescription = spoken },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(value, style = Kitchen.Type.sectionTitle, color = colors.onHerbContainer, textAlign = TextAlign.Center)
        Text(caption, style = Kitchen.Type.chip, color = colors.onHerbContainer, textAlign = TextAlign.Center)
    }
}

/** Plat suivant du calendrier, en bas de la fin de recette : « Demain soir », « Gratin de courgettes ». */
@Composable
fun UpNextCard(
    title: String,
    entry: MenuEntry,
    photosReady: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Row(
        modifier
            .kitchenCard()
            .clickable(onClick = onOpen)
            .heightIn(min = TicketDimens.rowMin)
            .padding(TicketDimens.spaceS)
            .testTag(TAG_UP_NEXT)
            .clearAndSetSemantics {
                contentDescription = "$title : ${entry.recipe.name}"
                role = Role.Button
                onClick("Ouvrir cette recette") {
                    onOpen()
                    true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        // Grand texte : la vignette laisse toute la largeur au nom du plat.
        if (!isLargeText()) DishThumbnail(homePhotos(entry, photosReady), UP_NEXT_PHOTO)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Kitchen.Type.meta, color = colors.inkMuted)
            Text(entry.recipe.name, style = Kitchen.Type.dishName, color = colors.ink)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.inkMuted)
    }
}

private val UP_NEXT_PHOTO = 44.dp
internal const val TAG_UP_NEXT = "recipeUpNext"
