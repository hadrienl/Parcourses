package fr.parcourses.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.KitchenTheme

/**
 * Racine (#212) : l'écran affiché, puis la barre des cinq onglets. La barre se retire en magasin, sous les écrans
 * communs et quand le clavier est ouvert ([keyboard]) ; l'écran garde alors sa composition, donc sa saisie et son
 * focus.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RootTabs(
    navigation: AppNavigation,
    invitations: Int,
    accountNeedsAttention: Boolean = false,
    keyboard: Boolean = WindowInsets.isImeVisible,
    content: @Composable () -> Unit,
) {
    val bar = navigation.showsTabBar && !keyboard
    Column(Modifier.fillMaxSize()) {
        // La barre occupe déjà la zone système du bas : les écrans ne la réservent pas une seconde fois.
        val consumed = if (bar) WindowInsets.navigationBars.only(WindowInsetsSides.Bottom) else WindowInsets()
        Box(Modifier.weight(1f).consumeWindowInsets(consumed)) { content() }
        if (bar) RootTabBar(navigation.tab, invitations, accountNeedsAttention, navigation::select)
    }
}

/**
 * Barre des cinq onglets. [invitations] : pastille de l'onglet Listes. [accountNeedsAttention] : point sur l'onglet
 * Compte, où À propos propose une action (session illisible, #51).
 */
@Composable
internal fun RootTabBar(
    selected: AppTab,
    invitations: Int,
    accountNeedsAttention: Boolean = false,
    onSelect: (AppTab) -> Unit,
) = KitchenTheme {
    val colors = Kitchen.colors
    val itemColors =
        NavigationBarItemDefaults.colors(
            selectedIconColor = colors.onAccentContainer,
            selectedTextColor = colors.ink,
            indicatorColor = colors.accentContainer,
            unselectedIconColor = colors.inkMuted,
            unselectedTextColor = colors.inkMuted,
        )
    BoxWithConstraints(Modifier.testTag(TAG_ROOT_TABS)) {
        val labels = labelDensity(maxWidth)
        NavigationBar(containerColor = colors.card) {
            AppTab.entries.forEach { tab ->
                val badge =
                    when (tab) {
                        AppTab.Lists -> TabBadge.Count(invitations).takeIf { invitations > 0 }
                        AppTab.Account -> TabBadge.Attention.takeIf { accountNeedsAttention }
                        else -> null
                    }
                NavigationBarItem(
                    selected = tab == selected,
                    onClick = { onSelect(tab) },
                    icon = { TabIcon(tab, badge, labels) },
                    label = {
                        CompositionLocalProvider(
                            LocalDensity provides labels,
                        ) { TabLabel(tab, tab == selected, badge) }
                    },
                    colors = itemColors,
                    modifier = Modifier.testTag("$TAG_ROOT_TAB.${tab.name}"),
                )
            }
        }
    }
}

private sealed interface TabBadge {
    data class Count(
        val value: Int,
    ) : TabBadge

    data object Attention : TabBadge
}

/** Icône et sa pastille, dont le texte suit la même échelle que les libellés : plus grand, il cacherait l'icône. */
@Composable
private fun TabIcon(
    tab: AppTab,
    badge: TabBadge?,
    labels: Density,
) = BadgedBox(
    badge = {
        when (badge) {
            null -> {
                Unit
            }

            TabBadge.Attention -> {
                Badge(containerColor = Kitchen.colors.accent)
            }

            is TabBadge.Count -> {
                CompositionLocalProvider(LocalDensity provides labels) {
                    Badge(containerColor = Kitchen.colors.accent, contentColor = Kitchen.colors.onAccent) {
                        Text("${badge.value}")
                    }
                }
            }
        }
    },
) {
    Icon(tab.icon, contentDescription = null)
}

@Composable
private fun TabLabel(
    tab: AppTab,
    selected: Boolean,
    badge: TabBadge?,
) {
    val title = stringResource(tab.title)
    // Material masque l'icône à TalkBack quand un libellé est affiché : la pastille se lit avec le libellé.
    val spoken =
        when (badge) {
            null -> title
            TabBadge.Attention -> stringResource(R.string.needs_attention, title)
            is TabBadge.Count -> "$title, ${pluralStringResource(R.plurals.tab_invitations, badge.value, badge.value)}"
        }
    Text(
        title,
        style = labelStyle.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/**
 * Échelle du texte des libellés : celle de l'appareil, réduite si le plus long ne tient pas en entier dans sa part
 * de la barre. La même pour tous.
 */
@Composable
private fun labelDensity(width: Dp): Density {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val titles = AppTab.entries.map { stringResource(it.title) }
    return remember(width, density, titles) {
        val plain = Density(density.density, fontScale = 1f)
        val longest = titles.maxOf { measurer.measure(it, labelStyle, density = plain).size.width }
        val room = with(density) { (width / titles.size - LABEL_MARGIN).toPx() }
        Density(density.density, density.fontScale.coerceAtMost(room / longest))
    }
}

private val AppTab.title
    get() =
        when (this) {
            AppTab.Today -> R.string.tab_today
            AppTab.Menus -> R.string.tab_menus
            AppTab.Recipes -> R.string.tab_recipes
            AppTab.Lists -> R.string.tab_lists
            AppTab.Account -> R.string.account_title
        }

private val AppTab.icon: Painter
    @Composable get() =
        when (this) {
            AppTab.Today -> KitchenIcons.today
            AppTab.Menus -> KitchenIcons.menus
            AppTab.Recipes -> KitchenIcons.recipes
            AppTab.Lists -> KitchenIcons.lists
            AppTab.Account -> KitchenIcons.account
        }

/** Mesuré en gras, sa forme la plus large : choisir un onglet ne change pas la taille des libellés. */
private val labelStyle = Kitchen.Type.chip.copy(fontSize = 12.sp, lineHeight = 16.sp)

/** Écart entre deux onglets (8 dp) et un peu d'air au bord. À cinq sur 360 dp, « Aujourd'hui » garde sa taille. */
private val LABEL_MARGIN = 10.dp

internal const val TAG_ROOT_TABS = "rootTabs"
internal const val TAG_ROOT_TAB = "rootTab"
