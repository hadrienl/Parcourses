package fr.parcourses.feature.lists

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getAlignmentLinePosition
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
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
 * Case, vignette, marque d'auteur et perle du fil centrées sur la première ligne du libellé, comme
 * `alignmentGuide(.firstTextBaseline)` et `.threadMarker` d'iOS : leur centre est une demi-hauteur de capitales (6 pour
 * un texte de 17) au-dessus de la ligne de base.
 */
@RunWith(AndroidJUnit4::class)
// xxhdpi : un écart d'un pixel à mdpi (1 dp) cacherait celui de la quantité, 1,3 dp.
@Config(application = Application::class, qualifiers = "xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // vraie mesure du texte : sans elle, rien ne passe à la ligne
class FirstLineAlignmentTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(content: @Composable () -> Unit) =
        rule.setContent { ParcoursesTheme { Box(Modifier.width(ROW_WIDTH)) { content() } } }

    private fun showList(row: ItemRow) =
        show {
            ListDetailScreen(
                state =
                    ListDetailUiState(
                        name = "Semaine",
                        sections = listOf(ItemSection("bakery", "Boulangerie", listOf(row))),
                        isLoaded = true,
                    ),
                input = TextFieldState(),
                onSubmit = {},
                onSuggestion = {},
                onToggle = {},
                onDelete = {},
                onBack = {},
                onDismissError = {},
            )
        }

    // Dernier nœud : la gouttière du titre de rayon précède celle de l'article.
    private fun node(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).onLast()

    private fun SemanticsNodeInteraction.centerY(): Dp = getUnclippedBoundsInRoot().let { (it.top + it.bottom) / 2 }

    /** Centre attendu : ligne de base du libellé moins la demi-hauteur des capitales. */
    private fun expectedCenter(label: String): Dp {
        val text = rule.onNode(hasText(label), useUnmergedTree = true)
        return text.getUnclippedBoundsInRoot().top + text.getAlignmentLinePosition(FirstBaseline) - CAP_HALF
    }

    private fun assertOnFirstLine(
        label: String,
        vararg tags: String,
    ) {
        val expected = expectedCenter(label)
        for (tag in tags) assertEquals(tag, expected.value, node(tag).centerY().value, TOLERANCE)
        // Libellé replié : la case n'est pas au milieu du texte, mais sur sa première ligne.
        val text = rule.onNode(hasText(label), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("libellé sur plusieurs lignes", text.bottom - text.top > LINE_HEIGHT * 2 - 1.dp)
    }

    @Test
    fun aWrappedListRowCentersItsCheckPhotoAndAuthorOnTheFirstLine() {
        showList(ItemRow("1", LONG, "2", "bakery", LONG, isChecked = false, authorMark = "M"))
        assertOnFirstLine(LONG, TAG_ITEM_CHECK, "$TAG_PRODUCT_AISLE.bakery", TAG_AUTHOR, TAG_THREAD_GUTTER)
    }

    @Test
    fun aWrappedReadOnlyRowCentersItsPhotoAndAuthorOnTheFirstLine() {
        show {
            ReadOnlyItemRow(
                ItemRow("1", LONG, "2", "bakery", LONG, isChecked = true, authorMark = "M"),
                Bead.Checked,
            ) {}
        }
        assertOnFirstLine(LONG, "$TAG_PRODUCT_AISLE.bakery", TAG_AUTHOR, TAG_THREAD_GUTTER)
    }

    /**
     * Une ligne courte reste centrée dans son couloir, à la hauteur minimale. La quantité, plus petite, ne donne pas sa
     * ligne de base à la ligne : c'est celle du nom.
     */
    @Test
    fun aShortListRowStaysCenteredInItsLane() {
        showList(ItemRow("1", "zorglub", "2", "bakery", "zorglub", isChecked = false))
        assertEquals(expectedCenter("zorglub").value, node(TAG_ITEM_CHECK).centerY().value, TOLERANCE)
        val row = rule.onNode(hasContentDescription("zorglub", substring = true)).centerY()
        assertEquals("contenu centré", row.value, node(TAG_ITEM_CONTENT).centerY().value, TOLERANCE)
    }

    private companion object {
        /** Assez long pour se replier sur 320 dp, quantité comprise. */
        const val LONG = "zorglub de campagne au levain naturel et aux graines"
        val ROW_WIDTH = 320.dp
        val CAP_HALF = 6.dp
        val LINE_HEIGHT = 23.dp
        const val TOLERANCE = 0.5f
    }
}
