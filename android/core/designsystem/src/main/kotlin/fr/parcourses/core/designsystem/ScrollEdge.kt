package fr.parcourses.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.ceil

/** Matière d'une bande : le contenu flouté, sous une teinte du fond de l'écran. */
@Immutable
internal data class EdgeMaterial(
    val color: Color,
    val tint: Float,
    val blurred: Boolean,
) {
    companion object {
        /** Teinte sous laquelle les textes des barres tiennent 4,5:1 quel que soit le contenu (`ScrollEdgeTest`). */
        const val TINT_OVER_BLUR = 0.78f

        /** Sans flou (avant Android 12), le texte qui défile resterait lisible : presque opaque. */
        const val TINT_WITHOUT_BLUR = 0.94f

        fun of(
            color: Color,
            canBlur: Boolean,
            highContrast: Boolean,
        ): EdgeMaterial =
            when {
                // Contraste augmenté : aplat, comme iOS.
                highContrast -> EdgeMaterial(color, tint = 1f, blurred = false)

                canBlur -> EdgeMaterial(color, TINT_OVER_BLUR, blurred = true)

                else -> EdgeMaterial(color, TINT_WITHOUT_BLUR, blurred = false)
            }
    }
}

/** Le contenu d'un écran, enregistré une fois par image : l'écran le montre net, les bandes le redessinent flouté. */
internal class Backdrop(
    val layer: GraphicsLayer,
    val material: EdgeMaterial,
)

@Composable
internal fun rememberBackdrop(color: Color): Backdrop {
    val layer = rememberGraphicsLayer()
    val highContrast = Ticket.accessibility.highContrast
    return remember(layer, color, highContrast) {
        val canBlur = BlurEffect(1f, 1f).isSupported()
        Backdrop(layer, EdgeMaterial.of(color, canBlur, highContrast))
    }
}

/** Enregistre le contenu, sur le fond de l'écran : le flou ne doit pas mélanger du vide. */
internal fun Modifier.backdropSource(backdrop: Backdrop): Modifier =
    if (!backdrop.material.blurred) {
        this
    } else {
        drawWithContent {
            val content: ContentDrawScope = this
            backdrop.layer.record {
                drawRect(backdrop.material.color)
                content.drawContent()
            }
            drawLayer(backdrop.layer)
        }
    }

internal enum class ScreenEdge { Top, Bottom }

/**
 * Présence d'une bande, de 0 à 1 : visible seulement quand du contenu passe dessous. Au repos, le premier et le dernier
 * élément restent nets.
 *
 * Lue au dessin, donc après la mesure de la même image : si le contenu arrive, ou revient déjà défilé, la bande est là
 * en même temps que lui. Seul un changement dû au défilement passe par un fondu.
 */
internal class EdgePresence(
    private val scroll: ScrollableState,
    private val edge: ScreenEdge,
    private val enabled: Boolean,
) {
    private val fade = Animatable(0f)

    /** Dernier état confié au fondu. */
    private var followed by mutableFloatStateOf(0f)

    private val target: Float
        get() {
            val covered = if (edge == ScreenEdge.Top) scroll.canScrollBackward else scroll.canScrollForward
            return if (covered && enabled) 1f else 0f
        }

    val value: Float
        get() {
            val now = target
            return if (now == followed || scroll.isScrollInProgress) fade.value else now
        }

    /** Suit le défilement tant que l'écran est affiché ; [still] : mouvements réduits, sans fondu. */
    suspend fun follow(still: Boolean) {
        snapshotFlow { target }.collectLatest { now ->
            val fades = scroll.isScrollInProgress && !still
            if (!fades) fade.snapTo(now)
            followed = now
            if (fades) fade.animateTo(now, tween(PRESENCE_MS))
        }
    }
}

@Composable
internal fun rememberEdgePresence(
    scroll: ScrollableState,
    edge: ScreenEdge,
    enabled: Boolean,
): EdgePresence {
    val presence = remember(scroll, edge, enabled) { EdgePresence(scroll, edge, enabled) }
    val still = Ticket.accessibility.reducedMotion
    LaunchedEffect(presence, still) { presence.follow(still) }
    return presence
}

/**
 * Bande d'un bord, dessinée derrière une barre. [solid] : hauteur pleine, en px, depuis le bord de l'écran ; au-delà,
 * la bande s'efface doucement sur [fade] px, en dépassant de la barre s'il le faut.
 */
@Composable
internal fun Modifier.edgeStrip(
    backdrop: Backdrop,
    edge: ScreenEdge,
    presence: EdgePresence,
    extent: DrawScope.() -> EdgeExtent,
): Modifier {
    val strip = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer()
    return drawBehind {
        val shown = presence.value
        if (shown > 0f) {
            val (solid, fade) = extent()
            val height = solid + fade
            // Toute la bande est composée en petit, puis agrandie : elle n'a que des formes douces.
            val small = Size(size.width / REDUCTION, height / REDUCTION)
            val area = IntSize(ceil(small.width).toInt(), ceil(small.height).toInt())
            if (area.width <= 0 || area.height <= 0) return@drawBehind
            val top = if (edge == ScreenEdge.Top) 0f else size.height - height
            val material = backdrop.material
            if (material.blurred) {
                val inContent = if (edge == ScreenEdge.Top) 0f else backdrop.layer.size.height - height
                blurred.clip = true
                blurred.renderEffect = blurEffect(BLUR.toPx() / REDUCTION)
                blurred.record(area) {
                    drawRect(material.color)
                    scale(1f / REDUCTION, pivot = Offset.Zero) {
                        translate(top = -inContent) { drawLayer(backdrop.layer) }
                    }
                }
            }
            strip.compositingStrategy = CompositingStrategy.Offscreen
            strip.alpha = shown
            strip.record(area) {
                if (material.blurred) drawLayer(blurred)
                drawRect(material.color, alpha = material.tint)
                drawRect(edgeMask(edge, solid / REDUCTION, small), blendMode = BlendMode.DstIn)
            }
            translate(top = top) { scale(REDUCTION, pivot = Offset.Zero) { drawLayer(strip) } }
        }
    }
}

/** Hauteurs d'une bande, en px : pleine, puis fondue. */
internal data class EdgeExtent(
    val solid: Float,
    val fade: Float,
)

private fun blurEffect(radius: Float) = BlurEffect(radius, radius, TileMode.Clamp)

/** Opaque sur la hauteur pleine, puis une courbe en S : un dégradé droit laisse une ligne visible à ses deux bouts. */
private fun edgeMask(
    edge: ScreenEdge,
    solid: Float,
    size: Size,
): Brush {
    val start = if (size.height > 0f) (solid / size.height).coerceIn(0f, 1f) else 1f
    val stops =
        FADE_CURVE.map { (position, alpha) -> start + (1f - start) * position to Color.Black.copy(alpha = alpha) }
    val fromEdge = arrayOf(0f to Color.Black, *stops.toTypedArray())
    return if (edge == ScreenEdge.Top) {
        Brush.verticalGradient(*fromEdge, startY = 0f, endY = size.height)
    } else {
        Brush.verticalGradient(*fromEdge, startY = size.height, endY = 0f)
    }
}

private val FADE_CURVE = listOf(0f to 1f, 0.25f to 0.84f, 0.5f to 0.5f, 0.75f to 0.16f, 1f to 0f)
private val BLUR = 20.dp

/** Les bandes sont calculées sur une image réduite d'autant dans chaque sens : même aspect, bien moins de travail. */
private const val REDUCTION = 4f
private const val PRESENCE_MS = 150
