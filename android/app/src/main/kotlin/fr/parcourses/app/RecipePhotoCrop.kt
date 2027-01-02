package fr.parcourses.app

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.parcourses.core.designsystem.KitchenTheme
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val MARGIN = 32.dp
private val REACH = 28.dp
private val HANDLE = 22.dp
private const val SHADE = 0.6f
private const val ZOOM_STEP = 1.25
private const val MOVE_STEP = 0.2
private const val PERCENT = 100
private const val CORNER_SHARE = 4

/** Photo et cadre à l'écran, en pixels de l'écran. */
internal data class RecipePhotoCropScene(
    val photo: Rect,
    val frame: Rect,
)

/** Recadrage en cours ; la photo se recadre sur [area], en pixels de la photo. */
internal class RecipePhotoCropState(
    private val photo: RecipePhotoSize,
    initial: RecipePhotoCropArea?,
) {
    var area by mutableStateOf(initial ?: RecipePhotoCropArea.whole(photo))
        private set

    /** Posé pendant qu'un bord est tiré : la photo ne bouge pas sous le cadre. */
    private var layout by mutableStateOf<RecipePhotoCropLayout?>(null)
    private var edges = emptySet<RecipePhotoCropEdge>()
    private var start = area
    private var pulled = Offset.Zero
    private var view by mutableStateOf(RecipePhotoSize(1.0, 1.0))
    private var margin = 0.0

    val settled get() = area.settled(photo)

    fun resize(
        size: RecipePhotoSize,
        margin: Double,
    ) {
        // Écran tourné pendant qu'un bord est tiré : la place retenue ne vaut plus.
        if (size != view) layout = null
        this.margin = margin
        view = size
    }

    fun scene(): RecipePhotoCropScene {
        val shown = if (layout == null) area.stretched(photo) else area
        val place = layout ?: RecipePhotoCropLayout.fitting(shown, view, margin)
        return RecipePhotoCropScene(rect(place.frame(RecipePhotoCropArea.whole(photo))), rect(place.frame(shown)))
    }

    fun press(
        point: Offset,
        reach: Double,
    ) {
        val place = RecipePhotoCropLayout.fitting(area, view, margin)
        layout = null
        edges = RecipePhotoCropLayout.edges(point.x.toDouble(), point.y.toDouble(), place.frame(area), reach)
        if (edges.isEmpty()) return
        layout = place
        start = area
        pulled = Offset.Zero
    }

    fun move(delta: Offset) {
        val held = layout
        if (held != null) {
            pulled += delta
            area = start.resized(edges, pulled.x / held.scale, pulled.y / held.scale, photo)
        } else {
            val scale = RecipePhotoCropLayout.fitting(area.stretched(photo), view, margin).scale
            area = area.moved(-delta.x / scale, -delta.y / scale)
        }
    }

    /** Un second doigt pendant qu'un bord est tiré : le cadre est rendu, le pincement prend la suite. */
    fun pinch(
        factor: Float,
        point: Offset,
    ) {
        layout = null
        val shown = area.stretched(photo)
        val frame = RecipePhotoCropLayout.fitting(shown, view, margin).frame(shown)
        area =
            area.zoomed(factor.toDouble(), (point.x - frame.x) / frame.width, (point.y - frame.y) / frame.height)
    }

    fun release() {
        layout = null
        area = settled
    }

    fun adjust(change: (RecipePhotoCropArea) -> RecipePhotoCropArea) {
        layout = null
        area = change(area).settled(photo)
    }

    private fun rect(area: RecipePhotoCropArea) =
        Rect(area.x.toFloat(), area.y.toFloat(), area.right.toFloat(), area.bottom.toFloat())
}

internal val Bitmap.photoSize get() = RecipePhotoSize(width.toDouble(), height.toDouble())

/** Exactement les pixels du cadre, sans rééchantillonnage. */
internal fun Bitmap.cropped(area: RecipePhotoCropArea): Bitmap {
    val kept = area.pixels(photoSize)
    return Bitmap.createBitmap(this, kept.x.toInt(), kept.y.toInt(), kept.width.toInt(), kept.height.toInt())
}

/** Recadrage au doigt (#423) : glisser déplace la photo, pincer l'agrandit, les bords et les coins se tirent. */
@Composable
internal fun RecipePhotoCrop(
    image: Bitmap,
    area: RecipePhotoCropArea?,
    close: () -> Unit,
    apply: (Bitmap, RecipePhotoCropArea) -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        KitchenTheme {
            Surface(Modifier.fillMaxSize()) {
                // Gardé à travers une rotation de l'écran.
                val state = retain(image) { RecipePhotoCropState(image.photoSize, area) }
                Column {
                    Text(
                        stringResource(R.string.recipe_import_crop),
                        Modifier.padding(16.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    RecipePhotoCropCanvas(image, state, Modifier.weight(1f).fillMaxWidth())
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = close) { Text(stringResource(R.string.recipe_import_cancel)) }
                        Button(onClick = { apply(image.cropped(state.settled), state.settled) }) {
                            Text(stringResource(R.string.recipe_import_done))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecipePhotoCropCanvas(
    image: Bitmap,
    state: RecipePhotoCropState,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(image) { image.asImageBitmap() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val progress = remember { Animatable(1f) }
    var from by remember { mutableStateOf<RecipePhotoCropScene?>(null) }
    // Du cadre affiché vers le cadre au repos ; un nouveau geste reprend la main aussitôt.
    val settle: (() -> Unit) -> Unit = { change ->
        from = state.scene()
        change()
        // Sans attendre : la première image de l'animation est déjà le cadre de départ.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            progress.snapTo(0f)
            progress.animateTo(1f)
        }
    }
    Canvas(
        modifier
            .background(Color.Black)
            .clipToBounds()
            // Un bord tiré au ras de l'écran ne déclenche pas le retour du système.
            .systemGestureExclusion()
            .onSizeChanged {
                state.resize(
                    RecipePhotoSize(it.width.toDouble(), it.height.toDouble()),
                    with(density) { MARGIN.toPx() }.toDouble(),
                )
            }.cropSemantics(state, image.photoSize, settle)
            .pointerInput(state) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    from = null
                    state.press(down.position, REACH.toPx().toDouble())
                    do {
                        val event = awaitPointerEvent()
                        state.follow(event)
                        event.changes.fastForEach { it.consume() }
                    } while (event.changes.fastAny { it.pressed })
                    settle(state::release)
                }
            },
    ) {
        val target = state.scene()
        val start = from
        val scene =
            if (start == null) {
                target
            } else {
                RecipePhotoCropScene(
                    lerp(start.photo, target.photo, progress.value),
                    lerp(start.frame, target.frame, progress.value),
                )
            }
        drawCropScene(bitmap, scene)
    }
}

private fun RecipePhotoCropState.follow(event: PointerEvent) {
    val zoom = event.calculateZoom()
    if (zoom != 1f) pinch(zoom, event.calculateCentroid(useCurrent = false))
    move(event.calculatePan())
}

@Composable
private fun Modifier.cropSemantics(
    state: RecipePhotoCropState,
    photo: RecipePhotoSize,
    settle: (() -> Unit) -> Unit,
): Modifier {
    val label = stringResource(R.string.recipe_crop_photo)
    val kept = state.settled

    fun percent(
        value: Double,
        total: Double,
    ) = (value / total * PERCENT).roundToInt()
    val value =
        stringResource(
            R.string.recipe_crop_value,
            percent(kept.x, photo.width),
            percent(kept.right, photo.width),
            percent(kept.y, photo.height),
            percent(kept.bottom, photo.height),
        )
    val changes: List<Pair<Int, (RecipePhotoCropArea) -> RecipePhotoCropArea>> =
        listOf(
            R.string.recipe_crop_zoom_in to { it.zoomed(ZOOM_STEP) },
            R.string.recipe_crop_zoom_out to { it.zoomed(1 / ZOOM_STEP) },
            R.string.recipe_crop_left to { it.moved(-it.width * MOVE_STEP, 0.0) },
            R.string.recipe_crop_right to { it.moved(it.width * MOVE_STEP, 0.0) },
            R.string.recipe_crop_up to { it.moved(0.0, -it.height * MOVE_STEP) },
            R.string.recipe_crop_down to { it.moved(0.0, it.height * MOVE_STEP) },
        )
    val actions =
        changes.map { (name, change) ->
            CustomAccessibilityAction(stringResource(name)) {
                settle { state.adjust(change) }
                true
            }
        }
    return testTag("recipePhotoCrop").semantics {
        contentDescription = label
        stateDescription = value
        customActions = actions
    }
}

private fun DrawScope.drawCropScene(
    image: ImageBitmap,
    scene: RecipePhotoCropScene,
) {
    val (photo, frame) = scene
    withTransform({
        translate(photo.left, photo.top)
        scale(photo.width / image.width, photo.height / image.height, Offset.Zero)
    }) { drawImage(image, filterQuality = FilterQuality.Medium) }
    clipRect(frame.left, frame.top, frame.right, frame.bottom, ClipOp.Difference) {
        drawRect(Color.Black, alpha = SHADE)
    }
    val line = 1.dp.toPx()
    val border = frame.inflate(line / 2)
    drawRect(Color.White, border.topLeft, border.size, style = Stroke(line))
    drawHandles(frame.inflate(2.dp.toPx()))
}

/** Poignées : quatre coins et quatre milieux de côté. */
private fun DrawScope.drawHandles(frame: Rect) {
    val width = 4.dp.toPx()
    val length = HANDLE.toPx()
    val horizontal = minOf(length, frame.width / CORNER_SHARE)
    val vertical = minOf(length, frame.height / CORNER_SHARE)

    fun bar(
        center: Offset,
        size: Size,
    ) = drawRect(Color.White, Offset(center.x - size.width / 2, center.y - size.height / 2), size)
    val flat = Size(horizontal + width, width)
    val upright = Size(width, vertical + width)
    for ((x, inward) in listOf(frame.left to horizontal / 2, frame.right to -horizontal / 2)) {
        for ((y, down) in listOf(frame.top to vertical / 2, frame.bottom to -vertical / 2)) {
            bar(Offset(x + inward, y), flat)
            bar(Offset(x, y + down), upright)
        }
        bar(Offset(x, frame.center.y), upright)
    }
    for (y in listOf(frame.top, frame.bottom)) bar(Offset(frame.center.x, y), flat)
}
