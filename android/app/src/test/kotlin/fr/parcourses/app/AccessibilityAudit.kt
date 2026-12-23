package fr.parcourses.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

private val MIN_TOUCH_TARGET = 48.dp
private const val TOLERANCE_PX = 1f

/**
 * Audit d'accessibilité : toute cible tactile (zone de toucher, marge minimale de Material comprise) fait au moins
 * 48 dp de côté et porte un libellé ; aucun texte n'est coupé en hauteur ni abrégé par une ellipse (grandes polices
 * comprises).
 */
internal fun ComposeContentTestRule.auditAccessibility() {
    val targets = onAllNodes(hasClickAction()).fetchSemanticsNodes()
    assertTrue("Aucune cible tactile", targets.isNotEmpty())
    val minimum = with(density) { MIN_TOUCH_TARGET.toPx() } - TOLERANCE_PX
    for (node in targets) {
        val config = node.config
        // Lien au fil d'un texte : Compose lui ajoute un nœud sans libellé, TalkBack lit le texte qui le porte.
        if (config.any { it.key.name == "LinkTestMarker" }) continue
        val label =
            config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString() +
                config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        assertTrue("Cible sans libellé : $config", label.isNotBlank())
        // Taille de la cible, ou sa zone de toucher si Material l'agrandit (bouton d'icône de 40 dp).
        val touch = node.touchBoundsInRoot
        val width = maxOf(node.size.width.toFloat(), touch.width)
        val height = maxOf(node.size.height.toFloat(), touch.height)
        assertTrue("Cible trop petite ($width x $height px) : $label", width >= minimum && height >= minimum)
    }
    val laidOut = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
    for (node in onAllNodes(laidOut, useUnmergedTree = true).fetchSemanticsNodes()) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        for (layout in layouts) {
            val text = layout.layoutInput.text
            assertFalse("Texte coupé en hauteur : $text", layout.didOverflowHeight)
            assertTrue("Texte abrégé : $text", (0 until layout.lineCount).none(layout::isLineEllipsized))
        }
    }
}
