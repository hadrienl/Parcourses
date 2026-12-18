package fr.parcourses.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Marques de la recette en cuisine (#202, lot 3 ; Android #226), décoratives : la ligne porte l'état lu. Mêmes noms
// qu'iOS.

private const val CHECK_SCALE = 0.6f
private const val NUMBER_SCALE = 0.48f
private const val FULL_TURN = 360f
private const val TOP = -90f

/** Taille qui suit le texte, jusqu'à `checkBoxMax`. */
@Composable
private fun scaled(size: Dp): Dp = minOf(size * LocalDensity.current.fontScale, Kitchen.Metrics.checkBoxMax)

/** Case ronde d'un ingrédient : `herb` pleine et cochée, ou contour `outline`. */
@Composable
fun KitchenCheck(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    val side = scaled(Kitchen.Metrics.checkBox)
    if (checked) CheckedDisc(side, modifier) else Box(modifier.size(side).outlined())
}

/** État d'une étape (`kitchen.color.status`). */
enum class StepPhase { Done, Current, Upcoming }

/** Numéro d'une étape : faite, coche `herb` ; en cours, `onAccent` sur `accent` ; à venir, `ink` dans un contour. */
@Composable
fun StepNumber(
    number: Int,
    phase: StepPhase,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val side = scaled(Kitchen.Metrics.stepNumber)
    when (phase) {
        StepPhase.Done -> {
            CheckedDisc(side, modifier)
        }

        StepPhase.Current -> {
            NumberDisc(number, side, colors.onAccent, modifier.size(side).background(colors.accent, CircleShape))
        }

        StepPhase.Upcoming -> {
            NumberDisc(number, side, colors.ink, modifier.size(side).outlined())
        }
    }
}

@Composable
private fun CheckedDisc(
    side: Dp,
    modifier: Modifier,
) {
    val colors = Kitchen.colors
    Box(modifier.size(side).background(colors.herb, CircleShape), contentAlignment = Alignment.Center) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = colors.onHerb,
            modifier = Modifier.size(side * CHECK_SCALE),
        )
    }
}

@Composable
private fun NumberDisc(
    number: Int,
    side: Dp,
    color: Color,
    modifier: Modifier,
) {
    // Le disque suit déjà le texte : le numéro se règle sur lui, pas une seconde fois sur l'échelle de police.
    val size = with(LocalDensity.current) { (side * NUMBER_SCALE).toSp() }
    Box(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(
            number.toString(),
            style = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = size, lineHeight = size),
            color = color,
        )
    }
}

@Composable
private fun Modifier.outlined() = border(2.dp, Kitchen.colors.outline, CircleShape)

/** Anneau de progression d'un en-tête de section : `herb` sur `divider`. Le texte porte le compte. */
@Composable
fun ProgressRing(
    done: Int,
    total: Int,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val fraction = if (total == 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    Box(
        modifier.size(Kitchen.Metrics.progressRing).drawBehind {
            val line = 3.dp.toPx()
            val stroke = Stroke(line, cap = StrokeCap.Round)
            val corner = Offset(line / 2, line / 2)
            val ring = Size(size.width - line, size.height - line)
            drawArc(colors.divider, 0f, FULL_TURN, useCenter = false, corner, ring, style = stroke)
            if (fraction > 0f) {
                drawArc(colors.herb, TOP, FULL_TURN * fraction, useCenter = false, corner, ring, style = stroke)
            }
        },
    )
}
