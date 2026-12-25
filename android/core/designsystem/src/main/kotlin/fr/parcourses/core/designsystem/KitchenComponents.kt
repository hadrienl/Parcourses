package fr.parcourses.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import fr.parcourses.core.model.RecipeStart
import java.util.Locale

/** Pastille d'état d'un plat (`kitchen.color.status`) : la couleur double toujours un libellé. Mêmes noms qu'iOS. */
sealed interface KitchenChipKind {
    val title: String

    data object Ready : KitchenChipKind {
        override val title = "Prêt à cuisiner"
    }

    data object Outdated : KitchenChipKind {
        override val title = "Modifié depuis les courses"
    }

    /** Toutes les étapes cochées sur ce téléphone (#184) : `inkMuted` et coche, sans fond. */
    data object Cooked : KitchenChipKind {
        override val title = "Cuisiné"
    }

    /** « À lancer la veille » (#225), sur safran. */
    data class StartAhead(
        val days: Int,
    ) : KitchenChipKind {
        override val title = RecipeStart.startLabel(days)
    }

    companion object {
        /** Pastilles d'un plat, dans l'ordre d'affichage : prêt, modifié depuis les courses, cuisiné, à lancer. */
        fun of(
            ready: Boolean,
            shoppingOutdated: Boolean,
            cooked: Boolean,
            startDaysBefore: Int? = null,
        ): List<KitchenChipKind> =
            buildList {
                if (ready) add(Ready)
                if (shoppingOutdated) add(Outdated)
                if (cooked) add(Cooked)
                startDaysBefore?.let { add(StartAhead(it)) }
            }

        /** Libellés lus, en minuscules : « prêt à cuisiner, cuisiné ». */
        fun spoken(kinds: List<KitchenChipKind>): List<String> = kinds.map { it.title.lowercase(Locale.FRENCH) }
    }
}

@Composable
fun KitchenChip(
    kind: KitchenChipKind,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val (foreground, background) =
        when (kind) {
            KitchenChipKind.Ready -> colors.onHerbContainer to colors.herbContainer
            KitchenChipKind.Outdated -> colors.onAccentContainer to colors.accentContainer
            KitchenChipKind.Cooked -> colors.inkMuted to null
            is KitchenChipKind.StartAhead -> colors.onSaffronContainer to colors.saffronContainer
        }
    Row(
        modifier
            .clip(CircleShape)
            .then(if (background != null) Modifier.background(background) else Modifier)
            .padding(horizontal = if (kind == KitchenChipKind.Cooked) 0.dp else 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (kind is KitchenChipKind.StartAhead) {
            Icon(KitchenIcons.startAhead, contentDescription = null, tint = foreground, modifier = Modifier.size(14.dp))
        } else if (kind != KitchenChipKind.Outdated) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = foreground, modifier = Modifier.size(14.dp))
        }
        Text(kind.title, style = Kitchen.Type.chip, color = foreground)
    }
}

/** Pastilles d'un plat, l'une sous l'autre : elles ne tiennent pas toujours côte à côte. */
@Composable
fun DishChips(
    kinds: List<KitchenChipKind>,
    modifier: Modifier = Modifier,
) {
    if (kinds.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        kinds.forEach { KitchenChip(it) }
    }
}

/** Surtitre en capitales à l'accent (« AUJOURD'HUI »). */
@Composable
fun KitchenKicker(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text.uppercase(Locale.FRENCH), style = Kitchen.Type.kicker, color = Kitchen.colors.accent, modifier = modifier)
}

/** Boutons de la cuisine (`kitchen.radius.button`). `Primary` : accent plein ; `Tonal` : `accentContainer`. */
enum class KitchenButtonKind { Primary, Tonal }

/**
 * Bouton de la cuisine : titre et icône ; titre seul en très grand texte, où l'icône coupait le titre en plein mot.
 * Hauteur minimale de 48 dp (52 dp pour le bouton principal).
 */
@Composable
fun KitchenButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: KitchenButtonKind = KitchenButtonKind.Primary,
    icon: Painter? = null,
    enabled: Boolean = true,
    /** Ce que fait le bouton, lu par TalkBack (« Appuyez deux fois pour… ») : l'indice d'iOS. */
    onClickLabel: String? = null,
) {
    val colors = Kitchen.colors
    val primary = kind == KitchenButtonKind.Primary
    // Indice posé seulement sur un bouton actif : désactivé, TalkBack n'annonce pas d'action qui ne ferait rien.
    val hint =
        if (onClickLabel != null && enabled) {
            Modifier.semantics { onClick(onClickLabel) { onClick().let { true } } }
        } else {
            Modifier
        }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier =
            modifier
                .then(
                    hint,
                ).heightIn(min = if (primary) TicketDimens.touchMin + 4.dp else TicketDimens.touchMin),
        shape = CircleShape,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (primary) colors.accent else colors.accentContainer,
                contentColor = if (primary) colors.onAccent else colors.onAccentContainer,
                disabledContainerColor = colors.band,
                // Désactivé : texte secondaire ; l'encre en contraste augmenté.
                disabledContentColor = if (Ticket.accessibility.highContrast) colors.ink else colors.inkMuted,
            ),
        contentPadding = ButtonDefaults.ContentPadding,
    ) {
        if (icon != null && !isLargeText()) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Box(Modifier.size(8.dp))
        }
        Text(title, style = Kitchen.Type.button, textAlign = TextAlign.Center)
    }
}

/** Icônes des boutons de la cuisine. */
object KitchenIcons {
    /** Maison de l'onglet Aujourd'hui (`house` d'iOS). */
    val today: Painter
        @Composable get() = rememberVectorPainter(Icons.Filled.Home)

    /** Calendrier de l'onglet Menus (`calendar` d'iOS). */
    val menus: Painter
        @Composable get() = rememberVectorPainter(Icons.Filled.DateRange)

    /** Liste de l'onglet Listes (`list.bullet` d'iOS). */
    val lists: Painter
        @Composable get() = rememberVectorPainter(Icons.AutoMirrored.Filled.List)

    /** Pastille du compte sans prénom, et « Se connecter » (`person.crop.circle` d'iOS). */
    val account: Painter
        @Composable get() = rememberVectorPainter(Icons.Filled.AccountCircle)

    /** Clé de « Connexion agents » (`key` d'iOS). */
    val agents: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_key)

    /** Minuteur de « Minuteries » (`timer` d'iOS). */
    val timer: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_timer)

    /** Cœur plein d'une recette favorite (`heart.fill` d'iOS). */
    val favorite: Painter
        @Composable get() = rememberVectorPainter(Icons.Filled.Favorite)

    /** Cœur vide (`heart` d'iOS). */
    val favoriteOff: Painter
        @Composable get() = rememberVectorPainter(Icons.Outlined.FavoriteBorder)

    /** Poêle de « Cuisiner » (`frying.pan` d'iOS). */
    val cook: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_cook)

    /** Flèches de « Agrandir la photo » (`arrow.up.left.and.arrow.down.right` d'iOS). */
    val enlarge: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_enlarge)

    /** Chariot de « Faire les courses » (`cart` d'iOS). */
    val shopping: Painter
        @Composable get() = rememberVectorPainter(Icons.Filled.ShoppingCart)

    /** Livre du carnet de recettes (`book` d'iOS). */
    val recipes: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_recipes)

    /** Lune de « À lancer la veille » (`moon.stars` d'iOS). */
    val startAhead: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_moon)

    /** Couverts de « À table en » (`fork.knife` d'iOS). */
    val table: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_table)

    /** Horloge de « Prép. » (`clock` d'iOS). */
    val preparation: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_clock)

    /** Flamme de « Cuisson » et « Sans cuisson » (`flame` d'iOS). */
    val cooking: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_flame)

    /** Sablier de « Attente » (`hourglass` d'iOS). */
    val waiting: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_hourglass)

    /** Deux personnes de la puce des parts (`person.2` d'iOS). */
    val servings: Painter
        @Composable get() = painterResource(R.drawable.ic_kitchen_servings)
}

/**
 * Boutons côte à côte s'ils tiennent chacun sur une ligne, l'un sous l'autre sinon. La décision suit la largeur
 * disponible et la taille du texte, jamais l'échelle seule : à 360 dp, « Cuisiner » se coupait dès 110 %.
 * Côte à côte, ils se partagent la largeur à parts égales, ou selon leur libellé si l'un d'eux dépasse sa part.
 */
@Composable
fun KitchenButtonRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = TicketDimens.spaceXs.roundToPx()
        val room = constraints.maxWidth - gap * (measurables.size - 1)
        val wanted = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val stacked = wanted.sum() > room
        val share = room / measurables.size.coerceAtLeast(1)
        val widths =
            when {
                stacked -> wanted.map { constraints.maxWidth }
                wanted.all { it <= share } -> wanted.map { share }
                else -> wanted.map { it + (room - wanted.sum()) / measurables.size }
            }
        val buttons = measurables.zip(widths) { button, width -> button.measure(Constraints.fixedWidth(width)) }
        val tallest = buttons.maxOfOrNull { it.height } ?: 0
        val height = if (stacked) buttons.sumOf { it.height } + gap * (buttons.size - 1) else tallest
        layout(constraints.maxWidth, height) {
            var offset = 0
            buttons.forEach { button ->
                if (stacked) {
                    button.placeRelative(0, offset)
                    offset += button.height + gap
                } else {
                    button.placeRelative(offset, (height - button.height) / 2)
                    offset += button.width + gap
                }
            }
        }
    }
}

/** Barre de progression : `herb` sur `divider`. Décorative, le texte porte le compte. */
@Composable
fun KitchenProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Box(
        modifier
            .fillMaxWidth()
            .height(Kitchen.Metrics.progressHeight)
            .clip(CircleShape)
            .background(colors.divider),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(Kitchen.Metrics.progressHeight)
                .background(colors.herb),
        )
    }
}

/** Titre de section de la cuisine, en en-tête, avec une action à droite (« Menus »). */
@Composable
fun HomeSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = TicketDimens.touchMin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = Kitchen.Type.sectionTitle,
            color = Kitchen.colors.ink,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        trailing()
    }
}

/** Carte de la cuisine : fond `card`, rayon `kitchen.radius.marche.card`. */
@Composable
fun Modifier.kitchenCard(): Modifier =
    fillMaxWidth()
        .clip(RoundedCornerShape(Kitchen.Radius.card))
        .background(Kitchen.colors.card)
