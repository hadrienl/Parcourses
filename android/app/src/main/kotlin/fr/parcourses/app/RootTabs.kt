package fr.parcourses.app

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.LocalTabBarInsets

/**
 * Racine (#212) : l'écran affiché, puis la barre des quatre onglets. La barre se retire quand le clavier est ouvert
 * ([keyboard]) ; l'écran garde alors sa composition, donc sa saisie et son focus. Elle est posée par-dessus : un écran
 * qui défile dessous ([scrollsUnderTabs]) lit sa place dans [LocalTabBarInsets], les autres s'arrêtent au-dessus
 * ([aboveTabs]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RootTabs(
    navigation: AppNavigation,
    invitations: Int,
    keyboard: Boolean = WindowInsets.isImeVisible && isSettled(),
    content: @Composable () -> Unit,
) {
    Scaffold(
        containerColor = Color.Transparent,
        contentColor = LocalContentColor.current,
        contentWindowInsets = WindowInsets(),
        bottomBar = {
            if (!keyboard) {
                RootTabBar(navigation.tab, invitations, floating = scrollsUnderTabs(navigation.current)) {
                    navigation.select(it)
                }
            }
        },
    ) { padding ->
        CompositionLocalProvider(
            LocalTabBarInsets provides WindowInsets(bottom = padding.calculateBottomPadding()),
            content = content,
        )
    }
}

/** Faux pendant qu'un écran se pose sur les onglets ou s'en va : le clavier est alors le sien, pas celui du fond. */
@Composable
private fun isSettled(): Boolean {
    val transition = LocalNavAnimatedContentScope.current.transition
    return transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible
}

/** Écrans déjà passés à `FloatingBarsScaffold` : leur contenu défile sous la barre d'onglets. */
internal fun scrollsUnderTabs(route: NavKey?): Boolean =
    route == Route.Today || route == Route.Lists || route is Route.ListDetail

/** Place un écran au-dessus de la barre d'onglets, qui occupe déjà la zone système du bas. */
@Composable
internal fun Modifier.aboveTabs(): Modifier {
    val tabs = LocalTabBarInsets.current
    return windowInsetsPadding(tabs).consumeWindowInsets(
        if (tabs.getBottom(LocalDensity.current) > 0) {
            WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        } else {
            WindowInsets()
        },
    )
}

/**
 * Barre des quatre onglets. [invitations] : pastille de l'onglet Listes. [floating] : sans fond, l'écran qui défile
 * dessous pose le sien ; les libellés passent à l'encre, seule lisible sur tous les contenus.
 */
@Composable
internal fun RootTabBar(
    selected: AppTab,
    invitations: Int,
    floating: Boolean = false,
    onSelect: (AppTab) -> Unit,
) = KitchenTheme {
    val colors = Kitchen.colors
    val itemColors =
        NavigationBarItemDefaults.colors(
            selectedIconColor = colors.onAccentContainer,
            selectedTextColor = colors.ink,
            indicatorColor = colors.accentContainer,
            unselectedIconColor = if (floating) colors.ink else colors.inkMuted,
            unselectedTextColor = if (floating) colors.ink else colors.inkMuted,
        )
    BoxWithConstraints(Modifier.testTag(TAG_ROOT_TABS)) {
        val labels = labelDensity(maxWidth)
        NavigationBar(containerColor = if (floating) Color.Transparent else colors.card) {
            AppTab.entries.forEach { tab ->
                val count = if (tab == AppTab.Lists) invitations else 0
                NavigationBarItem(
                    selected = tab == selected,
                    onClick = { onSelect(tab) },
                    icon = { TabIcon(tab, count, labels) },
                    label = {
                        CompositionLocalProvider(
                            LocalDensity provides labels,
                        ) { TabLabel(tab, tab == selected, count) }
                    },
                    colors = itemColors,
                    modifier = Modifier.testTag("$TAG_ROOT_TAB.${tab.name}"),
                )
            }
        }
    }
}

/** Icône et sa pastille, dont le texte suit la même échelle que les libellés : plus grand, il cacherait l'icône. */
@Composable
private fun TabIcon(
    tab: AppTab,
    invitations: Int,
    labels: Density,
) = BadgedBox(
    badge = {
        if (invitations > 0) {
            CompositionLocalProvider(LocalDensity provides labels) {
                Badge(containerColor = Kitchen.colors.accent, contentColor = Kitchen.colors.onAccent) {
                    Text("$invitations")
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
    invitations: Int,
) {
    val title = stringResource(tab.title)
    // Material masque l'icône à TalkBack quand un libellé est affiché : la pastille se lit avec le libellé.
    val spoken =
        if (invitations == 0) {
            title
        } else {
            "$title, ${pluralStringResource(R.plurals.tab_invitations, invitations, invitations)}"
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
 * Échelle du texte des libellés : celle de l'appareil, réduite si le plus long ne tient pas en entier dans un quart de
 * la barre. La même pour les quatre.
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
        }

private val AppTab.icon: Painter
    @Composable get() =
        when (this) {
            AppTab.Today -> KitchenIcons.today
            AppTab.Menus -> KitchenIcons.menus
            AppTab.Recipes -> KitchenIcons.recipes
            AppTab.Lists -> KitchenIcons.lists
        }

/** Mesuré en gras, sa forme la plus large : choisir un onglet ne change pas la taille des libellés. */
private val labelStyle = Kitchen.Type.chip.copy(fontSize = 12.sp, lineHeight = 16.sp)

/** Écart entre deux onglets de Material (8 dp), et autant d'air au bord de l'écran. */
private val LABEL_MARGIN = 16.dp

internal const val TAG_ROOT_TABS = "rootTabs"
internal const val TAG_ROOT_TAB = "rootTab"
