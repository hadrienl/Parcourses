package fr.parcourses.core.designsystem

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Place de la barre d'onglets, posée par-dessus les écrans : nulle quand elle n'est pas affichée. */
val LocalTabBarInsets = compositionLocalOf { WindowInsets() }

/** Bas réservé à une barre flottante : zone système ou barre d'onglets, la plus haute des deux. */
val floatingBarInsets: WindowInsets
    @Composable get() = WindowInsets.navigationBars.union(LocalTabBarInsets.current)

/** Marges d'une liste qui défile sous les barres : la place des barres, plus celles de l'écran. */
@Composable
fun PaddingValues.withMargins(
    horizontal: Dp = 0.dp,
    top: Dp = 0.dp,
    bottom: Dp = 0.dp,
): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(direction) + horizontal,
        end = calculateEndPadding(direction) + horizontal,
        top = calculateTopPadding() + top,
        bottom = calculateBottomPadding() + bottom,
    )
}

/**
 * Écran dont le contenu défile sous les barres, comme sur iOS (`floatingActionBar`, barre de navigation) : il va de
 * bord à bord, et chaque barre pose derrière elle une bande floutée qui s'efface vers le contenu.
 *
 * [content] reçoit la place des barres, à donner en `contentPadding` à la liste de [scroll] : son premier et son
 * dernier élément se dégagent entièrement. [bottomBar] porte ses propres fonds (boutons, saisie) et réserve
 * [floatingBarInsets] ; avec [bottomFloats] à faux, la bande est pleine sur toute sa hauteur, pour un texte posé à même
 * l'écran. Avec [bottomEdge] à faux, aucune bande en bas, comme `opaqueBottomBar` sur iOS (choix du magasin ;
 * le mode courses attend un dock en verre d'un seul tenant) : le flou rendait illisible le texte qui passe dessous.
 *
 * Le focus du clavier s'arrête hors des barres ([BarsBringIntoView]). TalkBack, lui, tient pour visible un élément
 * caché par une barre : pendant l'exploration au toucher, le contenu reste entre les barres.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingBarsScaffold(
    color: Color,
    scroll: ScrollableState,
    topBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    bottomBar: @Composable () -> Unit = {},
    bottomFloats: Boolean = true,
    bottomEdge: Boolean = true,
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val backdrop = rememberBackdrop(color)
    val between = isTouchExploring()
    val above = rememberEdgePresence(scroll, ScreenEdge.Top, enabled = !between)
    val below = rememberEdgePresence(scroll, ScreenEdge.Bottom, enabled = !between && bottomEdge)
    val insets = floatingBarInsets
    val covered = insets.union(WindowInsets.ime)
    Scaffold(
        modifier = modifier,
        containerColor = color,
        snackbarHost = snackbarHost,
        topBar = {
            Box(Modifier.edgeStrip(backdrop, ScreenEdge.Top, above) { EdgeExtent(size.height, FADE.toPx()) }) {
                topBar()
            }
        },
        bottomBar = {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier =
                    Modifier.fillMaxWidth().edgeStrip(backdrop, ScreenEdge.Bottom, below) {
                        if (bottomFloats) {
                            val solid = covered.getBottom(this).toFloat().coerceAtMost(size.height)
                            EdgeExtent(solid, maxOf(size.height - solid, FADE.toPx()))
                        } else {
                            EdgeExtent(size.height, FADE.toPx())
                        }
                    },
            ) {
                // Sans barre, la bande couvre encore la zone système et les onglets.
                Spacer(Modifier.windowInsetsBottomHeight(insets))
                bottomBar()
            }
        },
    ) { padding ->
        var height by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val inner = if (between) PaddingValues() else padding
        val spec =
            remember(density, inner, height) {
                with(density) {
                    BarsBringIntoView(
                        viewport = height.toFloat(),
                        top = inner.calculateTopPadding().toPx(),
                        bottom = inner.calculateBottomPadding().toPx(),
                    )
                }
            }
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { height = it.height }
                .backdropSource(backdrop)
                .then(if (between) Modifier.padding(padding) else Modifier)
                .consumeWindowInsets(padding),
        ) {
            CompositionLocalProvider(LocalBringIntoViewSpec provides spec) { content(inner) }
        }
    }
}

/**
 * Amène l'élément qui prend le focus entre les barres : par défaut, Compose s'arrête au bord de la liste, donc dessous.
 * Une liste qui n'a pas la hauteur de l'écran (rangée horizontale) garde la règle de Compose.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class BarsBringIntoView(
    private val viewport: Float,
    private val top: Float,
    private val bottom: Float,
) : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        if (containerSize != viewport) return super.calculateScrollDistance(offset, size, containerSize)
        val before = offset - top
        val after = offset + size - (containerSize - bottom)
        val fits = before >= 0f && after <= 0f
        val covers = before < 0f && after > 0f
        return when {
            fits || covers -> 0f
            abs(before) < abs(after) -> before
            else -> after
        }
    }
}

/** TalkBack en exploration au toucher, suivi pendant que l'écran est ouvert. */
@Composable
private fun isTouchExploring(): Boolean {
    val context = LocalContext.current
    val manager =
        remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager }
    var exploring by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { exploring = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        exploring = manager?.isTouchExplorationEnabled == true
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return exploring
}

/** Fondu au-delà d'une barre pleine. */
private val FADE = 20.dp
