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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.DishChips
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.DishThumbnailShape
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenButtonRow
import fr.parcourses.core.designsystem.KitchenChipKind
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.KitchenKicker
import fr.parcourses.core.designsystem.KitchenProgressBar
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.model.MenuEntry
import java.time.LocalDateTime

// Composants de l'accueil, direction « Marché » (#202, lot 2 ; Android #226). Noms repris de `kitchen.components`,
// communs à iOS et Android.

/** En-tête : salutation, date du jour en titre, illustration décorative (masquée en très grand texte). */
@Composable
fun HomeHeader(
    now: LocalDateTime,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(HomeSummary.greeting(now.hour), style = Kitchen.Type.greeting, color = colors.inkMuted)
            Text(
                HomeSummary.dateTitle(now.toLocalDate()),
                style = Kitchen.Type.dateTitle,
                color = colors.ink,
                modifier = Modifier.semantics { heading() }.testTag(TAG_HOME_DATE),
            )
        }
        // `kitchen.illustration.largeText` : masquée en très grand texte.
        if (!isLargeText()) {
            KitchenIllustration(KitchenIllustrations.Home, Modifier.width(Kitchen.Metrics.homeIllustration))
        }
    }
}

/** Ligne d'informations d'un plat. Mêmes noms qu'iOS (`DishMeta`). */
object DishMeta {
    /** « 2 parts », « 1 part », « 1,5 part », « Parts à préciser ». */
    fun servings(servings: Double?): String {
        if (servings == null) return "Parts à préciser"
        val number =
            if (servings % 1.0 == 0.0) {
                servings.toLong().toString()
            } else {
                java.text.DecimalFormat("0.###", java.text.DecimalFormatSymbols(HomeSummary.locale)).format(servings)
            }
        return "$number part${if (servings > 1) "s" else ""}"
    }

    /**
     * Carte de plat : « 4 parts ». Les durées (préparation, cuisson) viendront avec le ticket des temps de recette, qui
     * les ajoute sur les deux plateformes : rien n'est décodé ici.
     */
    fun compact(entry: MenuEntry): String = servings(entry.servings)
}

/** Libellé d'un plat pour le lecteur d'écran : « Curry, 4 parts, prêt à cuisiner ». Même nom qu'iOS. */
object DishSpeech {
    fun label(
        entry: MenuEntry,
        cooked: Boolean,
    ): String =
        (
            listOf(entry.recipe.name, DishMeta.compact(entry)) +
                KitchenChipKind.spoken(KitchenChipKind.of(entry.ready, entry.shoppingOutdated, cooked))
        ).joinToString(", ")
}

/** Carte « Aujourd'hui » : le plat du jour du calendrier choisi, « Cuisiner » et « Demain » ; ou « Rien de prévu ». */
@Composable
fun TonightCard(
    dishes: List<MenuEntry>,
    onCook: (MenuEntry) -> Unit,
    onMenus: () -> Unit,
    onTomorrow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier.padding(vertical = TicketDimens.spaceS),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        val dish = dishes.firstOrNull()
        if (dish != null) {
            // Grand texte : la vignette, décorative, laisse la place au texte.
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(TAG_TONIGHT_DISH),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
            ) {
                if (!isLargeText()) {
                    DishThumbnail(DishPhotos.photos(dish.recipe.ingredients), Kitchen.Metrics.tonight)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    KitchenKicker("Aujourd'hui")
                    Text(dish.recipe.name, style = Kitchen.Type.tonightTitle, color = colors.ink)
                    Text(DishMeta.compact(dish), style = Kitchen.Type.meta, color = colors.inkMuted)
                    if (dishes.size > 1) {
                        Text(
                            "Et aussi : ${dishes.drop(1).joinToString(", ") { it.recipe.name }}",
                            style = Kitchen.Type.meta,
                            color = colors.inkMuted,
                        )
                    }
                    DishChips(
                        KitchenChipKind.of(dish.ready, dish.shoppingOutdated, cooked = false),
                        Modifier.padding(top = 2.dp),
                    )
                }
            }
            KitchenButtonRow { buttonModifier ->
                KitchenButton(
                    "Cuisiner",
                    onClick = { onCook(dish) },
                    icon = KitchenIcons.cook,
                    modifier = buttonModifier.testTag(TAG_TONIGHT_COOK),
                )
                TomorrowButton(onTomorrow, buttonModifier)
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
            KitchenButtonRow { buttonModifier ->
                KitchenButton(
                    "Voir les menus",
                    onClick = onMenus,
                    kind = KitchenButtonKind.Tonal,
                    modifier = buttonModifier,
                )
                TomorrowButton(onTomorrow, buttonModifier)
            }
        }
    }
}

@Composable
private fun TomorrowButton(
    onTomorrow: () -> Unit,
    modifier: Modifier,
) {
    KitchenButton(
        "Demain",
        onClick = onTomorrow,
        kind = KitchenButtonKind.Tonal,
        modifier = modifier.testTag(TAG_TONIGHT_TOMORROW),
    )
}

/**
 * Bande des sept jours de la semaine en cours. Aujourd'hui en accent ; un jour avec un plat porte la vignette ronde de
 * son premier plat, un jour vide un cercle en pointillé. Un appui ouvre le jour. Chaque jour prend un septième de la
 * largeur, et davantage quand son texte grandit : la bande défile alors.
 */
@Composable
fun WeekStrip(
    days: List<WeekDay>,
    onDay: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = TicketDimens.spaceXs).testTag(TAG_WEEK_STRIP)) {
        val spacing = 4.dp
        val minCell = Kitchen.Metrics.weekDayMinWidth * fontScale
        val cell = maxOf(minCell, (maxWidth - spacing * (WEEK_DAYS - 1)) / WEEK_DAYS)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            days.forEach { day ->
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier
                        .width(cell)
                        .heightIn(min = Kitchen.Metrics.weekDayMinHeight)
                        .clip(shape)
                        .background(if (day.isToday) colors.accent else Color.Transparent)
                        .clickable(role = Role.Button, onClickLabel = "Ouvrir la journée") { onDay(day.id) }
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
                    WeekDayMark(day)
                }
            }
        }
    }
}

@Composable
private fun WeekDayMark(day: WeekDay) {
    val colors = Kitchen.colors
    val size = Kitchen.Metrics.weekStrip
    val entry = day.firstEntry
    if (entry != null) {
        DishThumbnail(
            DishPhotos.photos(entry.recipe.ingredients),
            size,
            shape = DishThumbnailShape.Circle,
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

/** Courses en cours : progression et prochains articles à prendre. */
@Composable
fun ShoppingCard(
    list: ListSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier
            .padding(vertical = TicketDimens.spaceS)
            .clearAndSetSemantics { contentDescription = shoppingLabel(list) },
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        ) {
            Icon(
                Icons.Filled.ShoppingCart,
                contentDescription = null,
                tint = colors.herb,
                modifier = Modifier.size(28.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(list.name, style = Kitchen.Type.dishName, color = colors.ink)
                Text(shoppingProgress(list), style = Kitchen.Type.meta, color = colors.inkMuted)
                KitchenProgressBar(if (list.total == 0) 0f else list.checked.toFloat() / list.total)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.inkMuted)
        }
        if (list.upcoming.isNotEmpty()) {
            Text(
                buildAnnotatedString {
                    append("À prendre : ")
                    withStyle(SpanStyle(color = colors.ink)) { append(upcomingText(list)) }
                },
                style = Kitchen.Type.meta,
                color = colors.inkMuted,
            )
        }
    }
}

private fun shoppingProgress(list: ListSummary): String {
    val base = "${list.checked} sur ${list.total} article${if (list.total > 1) "s" else ""}"
    return if (list.isShared) "$base · liste partagée" else base
}

private fun upcomingText(list: ListSummary): String {
    val more = list.remaining - list.upcoming.size
    val names = list.upcoming.joinToString(", ")
    return if (more > 0) "$names +$more" else names
}

private fun shoppingLabel(list: ListSummary): String =
    buildList {
        add("Courses en cours")
        add(list.name)
        add("${list.checked} sur ${list.total} articles cochés")
        if (list.isShared) add("liste partagée")
        if (list.upcoming.isNotEmpty()) {
            val more = list.remaining - list.upcoming.size
            add("à prendre : ${list.upcoming.joinToString(", ")}" + if (more > 0) " et $more autres" else "")
        }
    }.joinToString(", ")

private const val WEEK_DAYS = 7

internal const val TAG_HOME_DATE = "homeDate"
internal const val TAG_TONIGHT_DISH = "tonightDish"
internal const val TAG_TONIGHT_FREE = "tonightFree"
internal const val TAG_TONIGHT_COOK = "tonightCook"
internal const val TAG_TONIGHT_TOMORROW = "tonightTomorrow"
internal const val TAG_WEEK_STRIP = "weekStrip"
internal const val TAG_WEEK_DAY = "weekDay"
internal const val TAG_HOME_MENUS = "homeMenus"
internal const val TAG_CURRENT_SHOPPING = "currentShopping"
