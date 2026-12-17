package fr.parcourses.core.designsystem

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lisibilité des barres posées sur un contenu qui défile. */
class ScrollEdgeTest {
    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    /** Le pire contenu est uni, noir ou blanc : le flou ne fait que rapprocher les autres du milieu. */
    @Test
    fun barTextsStayReadableOverAnyContent() {
        for (dark in listOf(false, true)) {
            val colors = kitchenColors(dark)
            for (canBlur in listOf(false, true)) {
                val material = EdgeMaterial.of(colors.canvas, canBlur, highContrast = false)
                for (content in listOf(Color.Black, Color.White, colors.accent, colors.herb)) {
                    val under = material.color.copy(alpha = material.tint).compositeOver(content)
                    val case = "sombre=$dark flou=$canBlur contenu=$content"
                    assertTrue("$case encre ${contrast(colors.ink, under)}", contrast(colors.ink, under) >= 4.5)
                    // Seules les icônes de la barre (partage) sont à l'encre atténuée : 3:1.
                    val muted = contrast(colors.inkMuted, under)
                    assertTrue("$case encre atténuée $muted", muted >= 3.0)
                }
            }
        }
    }

    @Test
    fun highContrastIsOpaqueAndWithoutBlur() {
        val material = EdgeMaterial.of(Color.White, canBlur = true, highContrast = true)
        assertEquals(1f, material.tint)
        assertFalse(material.blurred)
    }

    private class FakeScroll : ScrollableState {
        override var isScrollInProgress = false
        override var canScrollBackward = false

        override fun dispatchRawDelta(delta: Float) = delta

        override suspend fun scroll(
            scrollPriority: MutatePriority,
            block: suspend ScrollScope.() -> Unit,
        ) = Unit
    }

    /** Aucun suivi n'a encore tourné : la bande lit l'état de l'image en cours, et n'attend pas la suivante. */
    @Test
    fun contentThatArrivesIsCoveredInTheSameFrame() {
        val scroll = FakeScroll()
        val presence = EdgePresence(scroll, ScreenEdge.Top, enabled = true)
        assertEquals(0f, presence.value)
        scroll.canScrollBackward = true
        assertEquals(1f, presence.value)
        // Défilement en cours : le fondu prend le relais, depuis son dernier état.
        scroll.isScrollInProgress = true
        assertEquals(0f, presence.value)
    }
}
