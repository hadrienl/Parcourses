package fr.parcourses.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.NavDisplay
import fr.parcourses.core.designsystem.Ticket

/**
 * Deux niveaux, comme sur iOS. Les onglets et leur barre forment l'écran du fond ([TabsRoot]) : la barre ne bouge pas
 * quand un écran glisse au-dessus d'un autre. Les écrans présentés en feuille ou en plein écran sur iOS
 * ([coversTabs]) se posent par-dessus et la recouvrent.
 *
 * Les piles des onglets restent décorées, affichées ou non : chacune garde ses modèles, son défilement et sa saisie.
 */
@Composable
internal fun TabsDisplay(
    navigation: AppNavigation,
    invitations: Int,
    onBack: () -> Unit,
    entries: (NavKey) -> NavEntry<NavKey>,
) {
    val tabs = AppTab.entries.associateWith { tab -> key(tab) { decorated(navigation.stack(tab), tab, entries) } }
    val overlay = decorated(navigation.overlay, null, entries)
    val uncovered = navigation.underTabs
    val open = tabs.getValue(navigation.tab)
    val shown =
        buildList {
            addAll(tabs.getValue(AppTab.Today).take(if (navigation.tab == AppTab.Today) uncovered else 1))
            if (navigation.tab != AppTab.Today) addAll(open.take(uncovered))
        }
    val root =
        NavEntry<NavKey>(TabsRoot) {
            RootTabs(navigation, invitations) { ScreenStack(shown, onBack) }
        }
    ScreenStack(listOf(root) + open.drop(uncovered) + overlay, onBack)
}

/** Une pile d'écrans et ses mouvements ([ScreenMotion]). */
@Composable
private fun ScreenStack(
    entries: List<NavEntry<NavKey>>,
    onBack: () -> Unit,
) {
    val still = Ticket.accessibility.reducedMotion
    HideKeyboardOnLeave(entries.size)
    NavDisplay(
        entries = entries,
        onBack = onBack,
        transitionSpec = {
            val inPlace = targetState.entries.last().metadata[OPENS_IN_PLACE] == true
            open(motion(targetState, initialState, still || inPlace))
        },
        popTransitionSpec = { close(motion(initialState, targetState, still)) },
        predictivePopTransitionSpec = { close(motion(initialState, targetState, still), followsFinger = true) },
    )
}

/** Un écran s'en va : son clavier part avec lui, sans attendre la fin du glissement. */
@Composable
private fun HideKeyboardOnLeave(depth: Int) {
    val keyboard = LocalSoftwareKeyboardController.current
    var known by remember { mutableIntStateOf(depth) }
    LaunchedEffect(depth) {
        if (depth < known) keyboard?.hide()
        known = depth
    }
}

/** Mouvement de l'écran [moving], qui arrive ou qui part, par rapport à [other]. */
@Suppress("UnusedReceiverParameter") // Réserve l'appel aux transitions.
private fun AnimatedContentTransitionScope<Scene<NavKey>>.motion(
    moving: Scene<NavKey>,
    other: Scene<NavKey>,
    still: Boolean,
): ScreenMotion {
    val from = other.entries.last().metadata[TAB_OF_ENTRY]
    val to = moving.entries.last().metadata[TAB_OF_ENTRY]
    return when {
        still -> ScreenMotion.None

        // Changer d'onglet n'est pas un mouvement dans une pile : l'écran est remplacé sur place, comme sur iOS.
        from != null && to != null && from != to -> ScreenMotion.None

        else -> moving.entries.last().metadata[MOTION_OF_ENTRY] as? ScreenMotion ?: ScreenMotion.None
    }
}

@Composable
private fun decorated(
    stack: List<NavKey>,
    tab: AppTab?,
    entries: (NavKey) -> NavEntry<NavKey>,
): List<NavEntry<NavKey>> =
    rememberDecoratedNavEntries(
        stack,
        listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
    ) { key ->
        val entry = entries(key)
        val motion =
            entry.metadata + (MOTION_OF_ENTRY to key.motion) +
                // Le bilan prend la place du mode courses, dans le même plein écran.
                (OPENS_IN_PLACE to (key is Route.ShoppingSummary))
        NavEntry(key, entry.contentKey, if (tab == null) motion else motion + (TAB_OF_ENTRY to tab)) {
            // Calque à soi : l'écran qui glisse est déplacé tel quel, sans être redessiné à chaque image.
            val layer = Modifier.graphicsLayer()
            Box(if (scrollsUnderTabs(key)) layer else layer.aboveTabs(), propagateMinConstraints = true) {
                entry.Content()
            }
        }
    }

/** Fond de la pile : les onglets. */
private data object TabsRoot : NavKey

private const val TAB_OF_ENTRY = "tab"
private const val MOTION_OF_ENTRY = "motion"
private const val OPENS_IN_PLACE = "inPlace"
