package fr.parcourses.feature.shopping

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getAlignmentLinePosition
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.Bead
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.TAG_ITEM_CHECK
import fr.parcourses.core.designsystem.TAG_PRODUCT_AISLE
import fr.parcourses.core.designsystem.TAG_THREAD_GUTTER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Mode courses : case, vignette, marque « coché par » et perle du fil centrées sur la première ligne du libellé, comme
 * `alignmentGuide(.firstTextBaseline)` et `.threadMarker` d'iOS (demi-hauteur des capitales : 6 pour 17, 7 pour 20).
 */
@RunWith(AndroidJUnit4::class)
// xxhdpi : un écart d'un pixel à mdpi (1 dp) cacherait celui de la quantité, 1,3 dp.
@Config(application = Application::class, qualifiers = "xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // vraie mesure du texte : sans elle, rien ne passe à la ligne
class FirstLineAlignmentTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(
        row: ShoppingRow,
        isNext: Boolean = false,
    ) = rule.setContent {
        ParcoursesTheme {
            Box(Modifier.width(320.dp)) {
                ItemRowContent(row, RowLook(Bead.Idle, threadKey = null, isNext = isNext), ShoppingActions())
            }
        }
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true)

    private fun SemanticsNodeInteraction.centerY(): Dp = getUnclippedBoundsInRoot().let { (it.top + it.bottom) / 2 }

    private fun label(text: String) = rule.onNode(hasText(text), useUnmergedTree = true)

    /** Centre attendu : ligne de base du libellé moins la demi-hauteur des capitales. */
    private fun expectedCenter(
        text: String,
        capHalf: Dp,
    ): Dp = label(text).getUnclippedBoundsInRoot().top + label(text).getAlignmentLinePosition(FirstBaseline) - capHalf

    @Test
    fun aWrappedRowCentersItsCheckPhotoAndMarkOnTheFirstLine() {
        show(ShoppingRow("1", LONG, "2", isChecked = true, aisleId = "bakery", checkedBy = "M"))
        val expected = expectedCenter(LONG, 6.dp)
        for (tag in listOf(TAG_ITEM_CHECK, "$TAG_PRODUCT_AISLE.bakery", TAG_CHECKED_BY, TAG_THREAD_GUTTER)) {
            assertEquals(tag, expected.value, node(tag).centerY().value, TOLERANCE)
        }
        val text = label(LONG).getUnclippedBoundsInRoot()
        assertTrue("libellé sur plusieurs lignes", text.bottom - text.top > 45.dp)
    }

    /** Prochain article, en plus grand : la demi-hauteur des capitales suit le texte (7 pour 20). */
    @Test
    fun theNextItemUsesItsLargerCapHalf() {
        show(ShoppingRow("1", LONG, "2", isChecked = false, aisleId = "bakery"), isNext = true)
        assertEquals(expectedCenter(LONG, 7.dp).value, node(TAG_ITEM_CHECK).centerY().value, TOLERANCE)
    }

    /** Une ligne courte reste centrée dans son couloir, à la hauteur minimale. */
    @Test
    fun aShortRowStaysCenteredInItsLane() {
        show(ShoppingRow("1", "zorglub", "2", isChecked = false, aisleId = "bakery"))
        assertEquals(expectedCenter("zorglub", 6.dp).value, node(TAG_ITEM_CHECK).centerY().value, TOLERANCE)
        assertEquals(node(TAG_ROW_LANE).centerY().value, label("zorglub").centerY().value, TOLERANCE)
    }

    private companion object {
        /** Assez long pour se replier sur 320 dp, quantité comprise. */
        const val LONG = "zorglub de campagne au levain naturel et aux graines"
        const val TOLERANCE = 0.5f
    }
}
