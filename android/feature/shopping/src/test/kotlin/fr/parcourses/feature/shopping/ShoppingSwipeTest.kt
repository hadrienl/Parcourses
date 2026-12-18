package fr.parcourses.feature.shopping

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.StandardPhotos
import fr.parcourses.core.designsystem.TAG_PRODUCT_PHOTO
import fr.parcourses.core.designsystem.TAG_SWIPE_ACTION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Balayage du mode courses aligné sur iOS (#226, lot 5) : vers le début de ligne seulement, il révèle « Pas trouvé » ;
 * au-delà de 60 % de la ligne, l'action part au relâcher, avec un retour au passage du seuil. Plus de coche au
 * balayage vers la fin de ligne.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ShoppingSwipeTest {
    @get:Rule
    val rule = createComposeRule()

    private val toggled = mutableListOf<String>()
    private val notFound = mutableListOf<String>()
    private val swiping = mutableListOf<Boolean>()
    private val haptics = mutableListOf<HapticFeedbackType>()

    private val apples = ShoppingRow("1", "pommes", "2", isChecked = false, aisleId = "produce")
    private val bread = ShoppingRow("2", "pain", null, isChecked = false, aisleId = "bakery")
    private val milk = ShoppingRow("3", "lait", null, isChecked = true, aisleId = "dairy")

    private fun show() {
        val state =
            ShoppingUiState(
                isLoaded = true,
                name = "Semaine",
                // Ligne tout juste cochée : elle reste à sa place jusqu'au tri suivant.
                toBuy = listOf(apples, bread, milk),
                sections =
                    listOf(
                        ShoppingSection("produce", "Fruits et légumes", listOf(apples)),
                        ShoppingSection("bakery", "Boulangerie, pâtisserie", listOf(bread)),
                        ShoppingSection("dairy", "Crèmerie", listOf(milk)),
                    ),
                knowledge = RouteKnowledge.Unknown,
            )
        val actions =
            ShoppingActions(
                onToggle = { toggled += it.id },
                onNotFound = { notFound += it.id },
                onSwiping = { swiping += it },
            )
        val recorder =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    haptics += hapticFeedbackType
                }
            }
        rule.setContent {
            ParcoursesTheme {
                CompositionLocalProvider(LocalHapticFeedback provides recorder) {
                    ShoppingScreen(state, TextFieldState(), actions, announce = null)
                }
            }
        }
    }

    /** Écart 5 de #226 : chaque article montre sa vignette, entre la case et le libellé, panier compris. */
    @Test
    fun rowsShowTheirPhotoBetweenTheBoxAndTheLabel() {
        show()
        for (label in listOf("pommes", "lait")) {
            rule
                .onNodeWithTag("$TAG_PRODUCT_PHOTO.${StandardPhotos.key(label)}", useUnmergedTree = true)
                .assertExists()
        }
    }

    private fun row(label: String) = rule.onNodeWithText(label, substring = true)

    private fun buttons() = rule.onAllNodesWithTag("$TAG_SWIPE_ACTION.Pas trouvé").fetchSemanticsNodes().size

    /** Glisser lent de [distance] px depuis la droite de la ligne (sans vitesse décisive). */
    private fun TouchInjectionScope.slowDrag(
        distance: Float,
        cancel: Boolean = false,
    ) {
        down(Offset(width - 120f, centerY))
        moveBy(Offset(-12f, 0f))
        val steps = 10
        repeat(steps) { moveBy(Offset(distance / steps, 0f), delayMillis = 50) }
        advanceEventTime(200)
        if (cancel) cancel() else up()
    }

    @Test
    fun aShortSwipeRevealsNotFoundWithoutDoingIt() {
        show()
        assertEquals(0, buttons())
        row("pommes").performTouchInput { swipe(Offset(centerX + 40f, centerY), Offset(centerX - 140f, centerY)) }
        rule.waitForIdle()
        assertEquals(1, buttons())
        assertEquals(emptyList<String>(), notFound)
        assertEquals(listOf(true, false), swiping)
        rule.onNodeWithTag("$TAG_SWIPE_ACTION.Pas trouvé").performClick()
        assertEquals(listOf("1"), notFound)
        assertEquals(0, buttons())
    }

    @Test
    fun aFullSwipeMarksTheItemNotFoundWithAFeedbackAtTheThreshold() {
        show()
        row("pommes").performTouchInput { slowDrag(-(width * 0.8f)) }
        rule.waitForIdle()
        assertEquals(listOf("1"), notFound)
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), haptics)
        assertEquals(0, buttons())
        assertEquals(emptyList<String>(), toggled)
    }

    /** En deçà du seuil, la ligne s'ouvre seulement ; un geste interrompu par le système ne fait rien. */
    @Test
    fun belowTheThresholdOrInterruptedNothingIsMarked() {
        show()
        row("pommes").performTouchInput { slowDrag(-(width * 0.35f)) }
        rule.waitForIdle()
        assertEquals(1, buttons())
        assertTrue(haptics.isEmpty())
        row("pain").performTouchInput { slowDrag(-(width * 0.8f), cancel = true) }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), notFound)
    }

    /** Vers la fin de ligne, rien : plus de coche au balayage, comme sur iOS. Une ligne cochée ne se balaie pas. */
    @Test
    fun swipingTowardsTheEndOrACheckedRowDoesNothing() {
        show()
        row("pommes").performTouchInput { swipe(Offset(centerX - 40f, centerY), Offset(centerX + 200f, centerY)) }
        row("lait").performTouchInput { swipe(Offset(centerX + 40f, centerY), Offset(centerX - 140f, centerY)) }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), toggled)
        assertEquals(0, buttons())
    }

    /** Une ligne ouverte : toucher une autre ligne la referme seulement, sans cocher. */
    @Test
    fun aTapElsewhereClosesTheOpenRowWithoutChecking() {
        show()
        row("pommes").performTouchInput { swipe(Offset(centerX + 40f, centerY), Offset(centerX - 140f, centerY)) }
        rule.waitForIdle()
        row("pain").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), toggled)
        assertEquals(0, buttons())
        row("pain").performClick()
        assertEquals(listOf("2"), toggled)
    }
}
