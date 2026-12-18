package fr.parcourses.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

// Bouton révélé par le balayage d'une ligne ([SwipeLane]).

/**
 * Bouton révélé, à la forme du balayage d'iOS 26 : capsule de 34 dp à 11 dp des bords de sa place, pictogramme
 * dedans, libellé dessous. Il naît d'une pastille et grandit avec la place découverte.
 */
@Composable
internal fun LaneButton(
    action: SwipeAction,
    labelColor: Color,
    slotWidth: Dp,
    onClick: () -> Unit,
) {
    val capsule = max(0f, slotWidth.value - CAPSULE_MARGIN * 2)
    Column(
        Modifier
            .width(slotWidth)
            .fillMaxHeight()
            .clickable(onClick = onClick)
            .semantics { contentDescription = action.label }
            .testTag("$TAG_SWIPE_ACTION.${action.label}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier
                .size(width = capsule.dp, height = min(CAPSULE_HEIGHT, capsule).dp)
                .clip(CircleShape)
                .background(action.tint),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                action.icon,
                contentDescription = null,
                tint = action.onTint,
                modifier = Modifier.size(20.dp).alpha(fadeIn(capsule, from = 18f, over = 12f)),
            )
        }
        // Une ligne, réduite jusqu'à moitié pour tenir dans sa place, comme sur iOS (texte très agrandi). Caché à
        // TalkBack : le bouton porte déjà ce libellé, qui serait sinon lu deux fois.
        val style = Ticket.type.meta
        BasicText(
            action.label,
            style = style.copy(color = labelColor),
            maxLines = 1,
            autoSize =
                TextAutoSize.StepBased(
                    minFontSize = style.fontSize * MIN_LABEL_SCALE,
                    maxFontSize = style.fontSize,
                ),
            modifier = Modifier.alpha(fadeIn(capsule, from = 40f, over = 16f)).clearAndSetSemantics {},
        )
    }
}

/** Pictogramme puis libellé apparaissent à mesure que la capsule grandit (dp), comme sur iOS. */
private fun fadeIn(
    capsule: Float,
    from: Float,
    over: Float,
): Float = ((capsule - from) / over).coerceIn(0f, 1f)

private const val CAPSULE_MARGIN = 11f
private const val CAPSULE_HEIGHT = 34f
private const val MIN_LABEL_SCALE = 0.5f
