package fr.parcourses.core.designsystem

import android.view.MotionEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Balayage d'une ligne, repris du couloir iOS (`RowLane.swift`, #115) : on balaie vers le début de ligne, le contenu
// découvre ses actions à la fin de ligne, sans confirmation. Balayage complet seulement pour une action seule qui le
// permet (`allowsFullSwipe` d'iOS, « Pas trouvé » du mode courses). Une seule ligne ouverte par liste. Le balayage
// n'est jamais la seule voie : la ligne propose les mêmes actions à TalkBack et au clavier.

/** Action révélée par le balayage (`LaneAction` d'iOS) : capsule [tint], pictogramme [onTint], libellé dessous. */
@Immutable
data class SwipeAction(
    val label: String,
    val icon: ImageVector,
    val tint: Color,
    val onTint: Color,
    val perform: () -> Unit,
    /** Balayage complet : l'action part au relâcher au-delà de [FULL_SWIPE_SHARE] du couloir (action seule). */
    val fullSwipe: Boolean = false,
)

/** Lignes balayables d'une liste : une seule ouverte à la fois (`openId` d'iOS). */
@Stable
class SwipeLanes {
    var openId by mutableStateOf<Any?>(null)
        internal set

    /** Referme la ligne ouverte ; `true` s'il y en avait une : le toucher qui l'a refermée ne fait rien d'autre. */
    fun close(): Boolean = (openId != null).also { openId = null }
}

@Composable
fun rememberSwipeLanes(): SwipeLanes = remember { SwipeLanes() }

/**
 * Couloir balayable de la ligne [id]. Sans [actions], il ne bouge pas, mais un balayage n'y devient pas un toucher.
 * Le geste ne démarre qu'après un mouvement horizontal dominant, hors des bords réservés au geste retour du
 * système ; un mouvement vertical laisse défiler la liste. Ligne fermée, un balayage vers la fin de ligne ne fait
 * rien.
 */
@Composable
fun SwipeLane(
    id: Any,
    lanes: SwipeLanes,
    actions: List<SwipeAction>,
    modifier: Modifier = Modifier,
    labelColor: Color = Ticket.colors.inkMuted,
    /** Balayage en cours (doigt posé et couloir pris) : la liste ne doit pas bouger sous le doigt. */
    onSwiping: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    var laneWidth by remember { mutableStateOf(0) }
    val slot = with(density) { (ACTION_WIDTH * fontScale).toPx() }
    // Un bouton seul ne dépasse pas la moitié de la ligne, comme sur iOS ; plusieurs, les trois quarts.
    val share = if (actions.size == 1) HALF else MAX_SHARE
    val width = if (laneWidth > 0) min(slot * actions.size, laneWidth * share) else slot * actions.size
    val full = actions.singleOrNull()?.takeIf { it.fullSwipe }
    val lane = rememberLaneMotion(id, lanes, width, laneWidth.toFloat(), full)
    val open = lanes.openId == id
    // Seuil du balayage complet franchi : un retour net, comme l'impact d'iOS.
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(lane) {
        snapshotFlow {
            lane.pastFull
        }.collect { if (it) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    }
    val swiping by rememberUpdatedState(onSwiping)
    LaunchedEffect(lane) { snapshotFlow { lane.dragging }.drop(1).collect { swiping(it) } }
    // Ligne retirée en plein geste : le balayage se termine avec elle.
    DisposableEffect(lane) { onDispose { if (lane.dragging) swiping(false) } }
    // Ligne refermée d'ailleurs (autre ligne balayée, toucher, action) : le couloir revient à sa place.
    LaunchedEffect(open, width) { lane.follow(open) }
    Box(
        modifier
            .clipToBounds()
            .onSizeChanged { laneWidth = it.width }
            .laneGesture(lane, enabled = actions.isNotEmpty()),
    ) {
        Box(Modifier.offset { IntOffset((lane.revealed.value * lane.sign).roundToInt(), 0) }) { content() }
        val shown = lane.revealed.value
        if (actions.isNotEmpty() && shown >= 1f) {
            Row(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(with(density) { shown.toDp() })
                    .fillMaxHeight(),
            ) {
                // Comme iOS, la première action est au bord de l'écran : à droite en français.
                val slotWidth = with(density) { (shown / actions.size).toDp() }
                actions.asReversed().forEach { action ->
                    LaneButton(action, labelColor, slotWidth) { lane.perform(action) }
                }
            }
        }
    }
}

/** Mouvement d'un couloir : décalage animé, ouverture et fermeture, pour la ligne [id] de [lanes]. */
@Stable
private class LaneMotion(
    val id: Any,
    val lanes: SwipeLanes,
    val width: Float,
    /** -1 : le début de ligne est à gauche (français) ; 1 : à droite (arabe). */
    val sign: Float,
    val reduced: Boolean,
    val scope: CoroutineScope,
    val revealed: Animatable<Float, *>,
    /** Largeur du couloir, en px ; 0 tant qu'il n'est pas mesuré. */
    val laneWidth: Float,
    /**
     * Action seule qui permet le balayage complet, sinon `null`. Lue dans l'état tenu par `rememberUpdatedState` :
     * toujours la dernière, sans écrire pendant la composition.
     */
    private val fullAction: State<SwipeAction?>,
) {
    val full: SwipeAction? get() = fullAction.value

    val isOpen get() = lanes.openId == id

    /** Doigt posé, couloir pris. */
    var dragging by mutableStateOf(false)

    /** Au-delà du seuil du balayage complet, doigt encore posé. */
    var pastFull by mutableStateOf(false)

    /** Distance qui déclenche le balayage complet, ou `null` s'il n'est pas permis. */
    private val fullDistance get() = if (full != null && laneWidth > 0f) laneWidth * FULL_SWIPE_SHARE else null

    suspend fun follow(open: Boolean) {
        if (!revealed.isRunning) revealed.animateTo(if (open) width else 0f, settle(reduced))
    }

    /** Une seule ligne ouverte : balayer celle-ci referme l'autre. */
    fun start() {
        if (!isOpen) lanes.openId = null
        dragging = true
    }

    fun drag(distance: Float) {
        val wanted = max(0f, distance)
        // Balayage complet permis : le couloir suit le doigt jusqu'au bord, sans résister.
        val shown = if (full != null && laneWidth > 0f) min(wanted, laneWidth) else resist(wanted, width)
        pastFull = fullDistance?.let { wanted > it } == true
        scope.launch { revealed.snapTo(shown) }
    }

    /** Relâcher : l'action part si le balayage complet a passé son seuil ; `true` dans ce cas. */
    fun release(distance: Float): Boolean {
        dragging = false
        pastFull = false
        val action = full?.takeIf { fullDistance?.let { distance > it } == true }
        action?.let(::perform)
        return action != null
    }

    fun settleTo(open: Boolean) {
        lanes.openId = if (open) id else lanes.openId.takeIf { it != id }
        scope.launch { revealed.animateTo(if (open) width else 0f, release(reduced)) }
    }

    fun perform(action: SwipeAction) {
        lanes.openId = null
        scope.launch { revealed.snapTo(0f) }
        action.perform()
    }
}

@Composable
private fun rememberLaneMotion(
    id: Any,
    lanes: SwipeLanes,
    width: Float,
    laneWidth: Float,
    full: SwipeAction?,
): LaneMotion {
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    val reduced = Ticket.accessibility.reducedMotion
    val scope = rememberCoroutineScope()
    val revealed = remember { Animatable(0f) }
    val fullSwipe = full != null
    val current = rememberUpdatedState(full)
    return remember(id, lanes, width, sign, reduced, laneWidth, fullSwipe) {
        LaneMotion(id, lanes, width, sign, reduced, scope, revealed, laneWidth, current)
    }
}

/** Seuils du geste, en pixels : bords d'écran réservés, seuil de mouvement, vitesse décisive. */
private data class LaneThresholds(
    val leftEdge: Int,
    val rightEdge: Int,
    val windowWidth: Int,
    val slop: Float,
    val fling: Float,
)

@Composable
private fun Modifier.laneGesture(
    lane: LaneMotion,
    enabled: Boolean,
): Modifier {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val gestures = WindowInsets.systemGestures
    val thresholds =
        with(density) {
            LaneThresholds(
                leftEdge = max(gestures.getLeft(this, direction), EDGE.roundToPx()),
                rightEdge = max(gestures.getRight(this, direction), EDGE.roundToPx()),
                windowWidth = LocalView.current.rootView.width,
                slop = LocalViewConfiguration.current.touchSlop,
                fling = FLING.toPx(),
            )
        }
    var windowLeft by remember { mutableStateOf(0f) }
    return onPlaced { windowLeft = it.positionInWindow().x }
        .pointerInput(lane, thresholds, enabled) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val x = windowLeft + down.position.x
                val inLane = x >= thresholds.leftEdge && x <= thresholds.windowWidth - thresholds.rightEdge
                // Sans action (article coché), le couloir ne bouge pas ; le seuil franchi est tout de même consommé
                // (`awaitSlop`) : un balayage ne devient pas un toucher qui décocherait la ligne.
                val start = if (inLane) awaitSlop(down, thresholds.slop) else null
                if (start != null && enabled) trackDrag(lane, start, thresholds.fling)
            }
        }
}

/** Le couloir suit le doigt jusqu'au relâcher, puis s'ouvre ou se referme. */
private suspend fun AwaitPointerEventScope.trackDrag(
    lane: LaneMotion,
    start: PointerInputChange,
    fling: Float,
) {
    lane.start()
    val base = lane.revealed.value
    val tracker = VelocityTracker()
    tracker.addPosition(start.uptimeMillis, start.position)
    var moved = 0f
    var cancelled = false
    do {
        val event = awaitPointerEvent()
        // Geste interrompu : Compose livre un relâcher synthétique, sans événement du système derrière lui.
        cancelled = event.motionEvent.let { it == null || it.actionMasked == MotionEvent.ACTION_CANCEL }
        val change = event.changes.firstOrNull { it.id == start.id }
        val held = change?.pressed == true
        if (change != null && held) {
            moved += change.positionChange().x * lane.sign
            tracker.addPosition(change.uptimeMillis, change.position)
            change.consume()
            lane.drag(base + moved)
        }
    } while (held)
    // Geste interrompu par le système (appel, notification) : Compose le livre comme un relâcher, la ligne s'ouvre ou
    // se referme de même. Aucune action ne part sans toucher son bouton.
    // Balayage complet : décidé sur la distance réelle seulement, comme iOS (un geste vif ne fait qu'ouvrir). Un geste
    // interrompu par le système ne déclenche rien.
    if (lane.release(if (cancelled) 0f else base + moved)) return
    val velocity = tracker.calculateVelocity().x * lane.sign
    val opens =
        when {
            abs(velocity) > fling -> velocity > 0
            else -> base + moved + velocity * PROJECTION > lane.width / 2
        }
    lane.settleTo(opens)
}

/**
 * Attend le seuil de mouvement : `null` si le geste revient au défilement (vertical) ou s'il s'arrête avant (doigt
 * levé, second doigt, geste pris ailleurs).
 */
private suspend fun AwaitPointerEventScope.awaitSlop(
    down: PointerInputChange,
    slop: Float,
): PointerInputChange? {
    var total = Offset.Zero
    var decided: Boolean? = null
    var change: PointerInputChange? = null
    while (decided == null) {
        val event = awaitPointerEvent()
        change = event.changes.firstOrNull { it.id == down.id }?.takeIf { event.changes.size == 1 }
        if (change == null || !change.pressed || change.isConsumed) {
            decided = false
        } else {
            total += change.positionChange()
            decided = decide(total, slop)
        }
    }
    return change?.takeIf { decided }?.also { it.consume() }
}

/** `true` : balayage du couloir ; `false` : le geste n'est pas pour lui ; `null` : pas encore assez de mouvement. */
private fun decide(
    total: Offset,
    slop: Float,
): Boolean? {
    val dx = abs(total.x)
    val dy = abs(total.y)
    return when {
        dy >= slop && dy >= dx -> false

        // Vers la fin de ligne, ligne fermée : rien ne bouge, mais le geste est pris, pour ne pas toucher la ligne.
        dx >= slop && dx > dy -> true

        else -> null
    }
}

/** Au-delà des boutons, le couloir résiste (sans balayage complet). */
private fun resist(
    distance: Float,
    width: Float,
): Float = if (distance <= width) distance else width + (distance - width) * RESISTANCE

private fun settle(reduced: Boolean) =
    if (reduced) {
        tween<Float>(
            REDUCED_MS,
            easing = FastOutSlowInEasing,
        )
    } else {
        spring(dampingRatio = 0.86f, stiffness = 440f)
    }

/** Relâcher : jamais de rebond, comme le balayage natif d'iOS. */
private fun release(reduced: Boolean) =
    if (reduced) tween<Float>(REDUCED_MS, easing = FastOutSlowInEasing) else spring(dampingRatio = 1f, stiffness = 320f)

const val TAG_SWIPE_ACTION = "swipeAction"

/** Largeur d'un bouton ouvert, avant agrandissement du texte. */
private val ACTION_WIDTH = 88.dp

/** Bords d'écran laissés au geste retour, au moins (24 pt sur iOS). */
private val EDGE = 24.dp
private const val MAX_SHARE = 0.75f
private const val HALF = 0.5f
private const val RESISTANCE = 0.3f

/** Part du couloir au-delà de laquelle le balayage complet part au relâcher (`LaneMotion.fullSwipeShare` d'iOS). */
const val FULL_SWIPE_SHARE = 0.6f

/** Vitesse au-delà de laquelle le sens du relâcher décide seul (300 pt/s sur iOS), par seconde. */
private val FLING = 300.dp
private const val PROJECTION = 0.15f
private const val REDUCED_MS = 200
