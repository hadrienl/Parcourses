package fr.parcourses.core.designsystem

import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import kotlin.math.min

/**
 * Ligne d'alignement du fil, comme `.threadMarker` d'iOS : centre de l'élément qui porte la perle (la case d'un
 * article). Publiée par [threadMarker], lue par [RowScope.onThreadMarker] et [RowScope.threadMarkerLane].
 */
val ThreadMarker = HorizontalAlignmentLine(::min)

/** Publie le centre de cet élément comme [ThreadMarker] : la perle de la gouttière s'y aligne. */
fun Modifier.threadMarker(): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height, mapOf(ThreadMarker to placeable.height / 2)) {
            placeable.place(0, 0)
        }
    }

/**
 * Gouttière centrée sur le [ThreadMarker] du couloir (voir [threadMarkerLane]), pas sur la ligne : la perle reste à
 * côté de la case quand celle-ci monte sur la première ligne d'un libellé replié.
 */
fun RowScope.onThreadMarker(): Modifier = Modifier.alignBy { it.measuredHeight / 2 }

/** Couloir aligné par son [ThreadMarker], en face de la gouttière ([onThreadMarker]). */
fun RowScope.threadMarkerLane(): Modifier = Modifier.alignBy(ThreadMarker)
