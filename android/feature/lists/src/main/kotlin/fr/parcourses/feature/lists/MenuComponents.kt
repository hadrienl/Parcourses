package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.DishChips
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.model.MenuEntry

// Composants « Marché » des menus (#202, lot 3 ; Android #226). Mêmes noms qu'iOS.

/**
 * Carte d'un plat de l'écran Menus : vignette, nom, durée et parts, pastilles. Texte agrandi : la vignette passe
 * au-dessus du nom, qui garde toute la largeur. Un appui ouvre la recette.
 */
@Composable
fun DishCard(
    entry: MenuEntry,
    cooked: Boolean,
    photosReady: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val content =
        modifier
            .kitchenCard()
            .clickable(onClick = onOpen)
            .heightIn(min = TicketDimens.touchMin)
            .padding(TicketDimens.spaceS)
            .testTag("$TAG_MENUS_DISH.${entry.id}")
            .clearAndSetSemantics {
                contentDescription = DishSpeech.label(entry, cooked)
                role = Role.Button
                onClick("Ouvrir la recette") {
                    onOpen()
                    true
                }
            }
    val size = minOf(Kitchen.Metrics.dishCard * LocalDensity.current.fontScale, Kitchen.Metrics.dishCardMax)
    if (isLargeText()) {
        Column(content, verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
            DishThumbnail(homePhotos(entry, photosReady), size, image = entry.recipe.image)
            DishCardTexts(entry, cooked)
        }
    } else {
        Row(
            content,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        ) {
            DishThumbnail(homePhotos(entry, photosReady), size, image = entry.recipe.image)
            DishCardTexts(entry, cooked, Modifier.weight(1f))
        }
    }
}

@Composable
private fun DishCardTexts(
    entry: MenuEntry,
    cooked: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(entry.recipe.name, style = Kitchen.Type.dishName, color = colors.ink)
        Text(DishMeta.compact(entry), style = Kitchen.Type.meta, color = colors.inkMuted)
        DishChips(entry.chipKinds(cooked), Modifier.padding(top = 2.dp))
    }
}

/** Jour sans plat (`FreeEvening`) : « Soirée libre », carte en pointillé avec l'illustration de la lune. */
@Composable
fun FreeEveningCard(
    isToday: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val outline = colors.outline
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = TicketDimens.rowMin)
            .drawBehind {
                val line = 1.5.dp.toPx()
                drawRoundRect(
                    outline,
                    topLeft = Offset(line / 2, line / 2),
                    size = Size(size.width - line, size.height - line),
                    cornerRadius = CornerRadius(Kitchen.Radius.card.toPx()),
                    style =
                        Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                )
            }.padding(TicketDimens.spaceS)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        if (!isLargeText()) {
            KitchenIllustration(KitchenIllustrations.FreeEvening, Modifier.width(Kitchen.Metrics.freeEvening))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Soirée libre", style = Kitchen.Type.dishName, color = colors.ink)
            Text(
                if (isToday) "Rien de prévu aujourd'hui." else "Rien de prévu ce jour-là.",
                style = Kitchen.Type.meta,
                color = colors.inkMuted,
            )
        }
    }
}

/**
 * Grande carte d'un plat de la vue jour : bandeau composé (`kitchen.photo.dayCard`), pastilles, nom, durées et parts,
 * « Cuisiner ». En clair, la vignette se fond dans un bandeau `photoBackdrop` ; en sombre, elle est posée en carreau
 * sur un bandeau `band`, qui reste sombre.
 */
@Composable
fun DayDishCard(
    entry: MenuEntry,
    cooked: Boolean,
    photosReady: Boolean,
    onCook: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val dark = Kitchen.isDark
    Column(modifier.kitchenCard()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(Kitchen.Metrics.dayBand)
                .background(if (dark) colors.band else colors.photoBackdrop),
            contentAlignment = Alignment.Center,
        ) {
            DishThumbnail(
                homePhotos(entry, photosReady),
                if (dark) Kitchen.Metrics.dayBandTile else Kitchen.Metrics.dayBand,
                image = entry.recipe.image,
            )
        }
        Column(
            Modifier.padding(TicketDimens.spaceM),
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .testTag("$TAG_DAY_DISH.${entry.id}")
                    .clearAndSetSemantics { contentDescription = DishSpeech.label(entry, cooked, detailed = true) },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DishChips(entry.chipKinds(cooked))
                Text(entry.recipe.name, style = Kitchen.Type.sectionTitle, color = colors.ink)
                Text(DishMeta.detailed(entry), style = Kitchen.Type.meta, color = colors.inkMuted)
            }
            KitchenButton(
                "Cuisiner",
                onClick = onCook,
                icon = KitchenIcons.cook,
                // Plusieurs plats le même jour : le lecteur d'écran dit lequel s'ouvre.
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("$TAG_DAY_COOK.${entry.id}")
                        .semantics { onClick("Ouvrir la recette de ${entry.recipe.name}", null) },
            )
        }
    }
}

internal const val TAG_MENUS_DISH = "menusDish"
internal const val TAG_DAY_DISH = "dayDish"
internal const val TAG_DAY_COOK = "dayCook"
