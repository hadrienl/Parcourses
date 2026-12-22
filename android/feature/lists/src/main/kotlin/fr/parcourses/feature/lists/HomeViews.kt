package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.parcourses.core.designsystem.DishChips
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.DishThumbnailShape
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenButtonRow
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.KitchenKicker
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.model.MenuEntry
import java.time.LocalDateTime

// Composants de l'accueil, direction « Marché » (#202, lot 2 ; Android #226). Noms repris de `kitchen.components`,
// communs à iOS et Android.

/**
 * En-tête : salutation, date du jour en titre, illustration décorative. L'illustration s'efface en très grand texte, ou
 * dès qu'un mot de la date serait coupé à côté d'elle (petit écran, texte agrandi).
 */
@Composable
fun HomeHeader(
    now: LocalDateTime,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val illustrated = !isLargeText()
    Layout(
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(HomeSummary.greeting(now.hour), style = Kitchen.Type.greeting, color = colors.inkMuted)
                Text(
                    HomeSummary.dateTitle(now.toLocalDate()),
                    style = Kitchen.Type.dateTitle,
                    color = colors.ink,
                    modifier = Modifier.semantics { heading() }.testTag(TAG_HOME_DATE),
                )
            }
            if (illustrated) {
                KitchenIllustration(KitchenIllustrations.Home, Modifier.width(Kitchen.Metrics.homeIllustration))
            }
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val beside = constraints.maxWidth - (Kitchen.Metrics.homeIllustration + TicketDimens.spaceS).roundToPx()
        val fits = illustrated && measurables.first().minIntrinsicWidth(Constraints.Infinity) <= beside
        val title = measurables.first().measure(Constraints.fixedWidth(if (fits) beside else constraints.maxWidth))
        val picture = if (fits) measurables.last().measure(Constraints()) else null
        layout(constraints.maxWidth, maxOf(title.height, picture?.height ?: 0)) {
            title.placeRelative(0, 0)
            picture?.placeRelative(constraints.maxWidth - picture.width, 0)
        }
    }
}

/** Carte « Aujourd'hui » : le plat du jour du calendrier choisi, « Cuisiner » et « Demain » ; ou « Rien de prévu ». */
@Composable
fun TonightCard(
    dishes: List<MenuEntry>,
    onCook: (MenuEntry) -> Unit,
    onMenus: () -> Unit,
    onTomorrow: () -> Unit,
    modifier: Modifier = Modifier,
    photosReady: Boolean = true,
) {
    val colors = Kitchen.colors
    Column(
        modifier.padding(vertical = TicketDimens.spaceS),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        val dish = dishes.firstOrNull()
        if (dish != null) {
            TonightDish(dish, others = dishes.drop(1), photosReady)
            KitchenButtonRow {
                KitchenButton(
                    "Cuisiner",
                    onClick = { onCook(dish) },
                    icon = KitchenIcons.cook,
                    modifier = Modifier.testTag(TAG_TONIGHT_COOK),
                    onClickLabel = "Ouvrir la recette de ${dish.recipe.name}",
                )
                TomorrowButton(onTomorrow)
            }
        } else {
            Column(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(TAG_TONIGHT_FREE),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                KitchenKicker("Aujourd'hui")
                Text("Rien de prévu aujourd'hui", style = Kitchen.Type.tonightTitle, color = colors.ink)
                Text(
                    "Une soirée libre. Ajoutez un plat depuis vos menus.",
                    style = Kitchen.Type.meta,
                    color = colors.inkMuted,
                )
            }
            KitchenButtonRow {
                KitchenButton(
                    "Voir les menus",
                    onClick = onMenus,
                    kind = KitchenButtonKind.Tonal,
                )
                TomorrowButton(onTomorrow)
            }
        }
    }
}

@Composable
private fun TonightDish(
    dish: MenuEntry,
    others: List<MenuEntry>,
    photosReady: Boolean,
) {
    val colors = Kitchen.colors
    // Grand texte : la vignette, décorative, laisse la place au texte.
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(TAG_TONIGHT_DISH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        if (!isLargeText()) {
            DishThumbnail(homePhotos(dish, photosReady), Kitchen.Metrics.tonight, image = dish.recipe.image)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            KitchenKicker("Aujourd'hui")
            Text(dish.recipe.name, style = Kitchen.Type.tonightTitle, color = colors.ink)
            Text(DishMeta.compact(dish), style = Kitchen.Type.meta, color = colors.inkMuted)
            if (others.isNotEmpty()) {
                Text(
                    "Et aussi : ${others.joinToString(", ") { it.recipe.name }}",
                    style = Kitchen.Type.meta,
                    color = colors.inkMuted,
                )
            }
            DishChips(
                dish.chipKinds(cooked = false),
                Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun TomorrowButton(onTomorrow: () -> Unit) {
    KitchenButton(
        "Demain",
        onClick = onTomorrow,
        kind = KitchenButtonKind.Tonal,
        modifier = Modifier.testTag(TAG_TONIGHT_TOMORROW),
        onClickLabel = "Ouvrir les plats de demain",
    )
}

/**
 * Bande des sept jours de la semaine en cours. Aujourd'hui en accent ; un jour avec un plat porte la vignette ronde de
 * son premier plat, un jour vide un cercle en pointillé. Un appui ouvre le jour. Chaque jour prend un septième de la
 * largeur, et 48 dp au moins, davantage quand son texte grandit : la bande défile alors, aujourd'hui en vue. Les zones
 * d'appui se touchent ; l'écart de 4 dp n'est que dessiné.
 */
@Composable
fun WeekStrip(
    days: List<WeekDay>,
    onDay: (String) -> Unit,
    modifier: Modifier = Modifier,
    photosReady: Boolean = true,
) {
    val colors = Kitchen.colors
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = TicketDimens.spaceXs).testTag(TAG_WEEK_STRIP)) {
        val minCell = Kitchen.Metrics.weekDayMinWidth * fontScale
        val cell = maxOf(minCell, maxWidth / WEEK_DAYS)
        // Aujourd'hui au milieu de la partie visible quand la bande défile (dimanche, petit écran, grand texte).
        val start = cell * days.indexOfFirst { it.isToday } - (maxWidth - cell) / 2
        val scroll = rememberScrollState(with(LocalDensity.current) { start.roundToPx() }.coerceAtLeast(0))
        Row(Modifier.horizontalScroll(scroll)) {
            days.forEach { day ->
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier
                        .width(cell)
                        .heightIn(min = Kitchen.Metrics.weekDayMinHeight)
                        .clickable(role = Role.Button, onClickLabel = "Ouvrir la journée") { onDay(day.id) }
                        .padding(horizontal = 2.dp)
                        .clip(shape)
                        .background(if (day.isToday) colors.accent else Color.Transparent)
                        .padding(vertical = 6.dp, horizontal = 2.dp)
                        .testTag("$TAG_WEEK_DAY.${day.id}")
                        .clearAndSetSemantics { contentDescription = weekDayLabel(day) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        day.letter,
                        style = Kitchen.Type.chip.copy(fontSize = 13.sp),
                        color = if (day.isToday) colors.onAccent else colors.inkMuted,
                    )
                    Text(
                        day.number.toString(),
                        style = Kitchen.Type.dishName,
                        color = if (day.isToday) colors.onAccent else colors.ink,
                    )
                    WeekDayMark(day, photosReady)
                }
            }
        }
    }
}

/** Photos d'un plat, ou aucune tant qu'elles ne sont pas prêtes : ni catalogue ni décodage pendant la composition. */
internal fun homePhotos(
    dish: MenuEntry,
    ready: Boolean,
) = if (ready) DishPhotos.photos(dish.recipe.ingredients) else emptyList()

@Composable
private fun WeekDayMark(
    day: WeekDay,
    photosReady: Boolean,
) {
    val colors = Kitchen.colors
    val size = Kitchen.Metrics.weekStrip
    val entry = day.firstEntry
    if (entry != null) {
        DishThumbnail(
            homePhotos(entry, photosReady),
            size,
            shape = DishThumbnailShape.Circle,
            image = entry.recipe.image,
            modifier =
                if (day.isToday) {
                    Modifier.border(1.5.dp, colors.onAccent, CircleShape)
                } else {
                    Modifier
                },
        )
    } else {
        val stroke = if (day.isToday) colors.onAccent else colors.outline
        Box(
            Modifier.size(size).drawBehind {
                val width = 1.5.dp.toPx()
                drawRoundRect(
                    color = stroke,
                    topLeft =
                        androidx.compose.ui.geometry
                            .Offset(width / 2, width / 2),
                    size =
                        androidx.compose.ui.geometry
                            .Size(this.size.width - width, this.size.height - width),
                    cornerRadius = CornerRadius(this.size.width / 2),
                    style =
                        Stroke(
                            width = width,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                        ),
                )
            },
        )
    }
}

private fun weekDayLabel(day: WeekDay): String =
    buildList {
        add(day.fullName)
        if (day.isToday) add("aujourd'hui")
        add(if (day.dishes.isEmpty()) "aucun plat" else day.dishes.joinToString(", "))
    }.joinToString(", ")

private const val WEEK_DAYS = 7

internal const val TAG_HOME_START_BANNER = "recipeStartBanner"
internal const val TAG_HOME_DATE = "homeDate"
internal const val TAG_TONIGHT_DISH = "tonightDish"
internal const val TAG_TONIGHT_FREE = "tonightFree"
internal const val TAG_TONIGHT_COOK = "tonightCook"
internal const val TAG_TONIGHT_TOMORROW = "tonightTomorrow"
internal const val TAG_WEEK_STRIP = "weekStrip"
internal const val TAG_WEEK_DAY = "weekDay"
internal const val TAG_HOME_RECIPES = "homeRecipes"
internal const val TAG_HOME_MENUS = "homeMenus"
internal const val TAG_CURRENT_SHOPPING = "currentShopping"
