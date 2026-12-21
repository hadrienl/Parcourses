package fr.parcourses.feature.lists

import android.app.Application
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Barres flottantes du design system ; testées ici, où Robolectric est déjà disponible. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class FloatingBarsScaffoldTest {
    @get:Rule
    val rule = createComposeRule()

    private var scroll = LazyListState()
    private var rows by mutableIntStateOf(ROWS)

    private fun show() {
        rule.setContent {
            ParcoursesTheme {
                FloatingBarsScaffold(
                    color = Color.White,
                    scroll = scroll,
                    topBar = { Box(Modifier.fillMaxWidth().height(64.dp).testTag("top")) },
                    bottomBar = { Box(Modifier.fillMaxWidth().height(96.dp).testTag("bottom")) },
                ) { bars ->
                    LazyColumn(Modifier.fillMaxSize().testTag("list"), scroll, contentPadding = bars) {
                        items(rows) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(72.dp)
                                    .testTag("row$it")
                                    .background(Color.Red)
                                    .focusable(),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun jumpTo(index: Int) {
        rule.runOnIdle { runBlocking { scroll.scrollToItem(index) } }
        rule.waitForIdle()
    }

    private fun assertBetweenTheBars(tag: String) {
        val row = bounds(tag)
        assertTrue("$tag ${row.top} sous la barre du haut", row.top >= bounds("top").bottom)
        assertTrue("$tag ${row.bottom} sous la barre du bas", row.bottom <= bounds("bottom").top)
    }

    /** La liste occupe tout l'écran, et ses deux bouts se dégagent entièrement des barres. */
    @Test
    fun theListRunsUnderTheBarsAndItsEndsClearThem() {
        show()
        assertEquals(0f, bounds("list").top)
        assertEquals(bounds("bottom").bottom, bounds("list").bottom)
        assertBetweenTheBars("row0")
        jumpTo(ROWS - 1)
        assertBetweenTheBars("row${ROWS - 1}")
    }

    /** Au clavier, l'élément qui prend le focus sort de dessous les barres. */
    @Test
    fun theFocusedRowLeavesTheBars() {
        show()
        val hidden = (0 until ROWS).first { bounds("row$it").bottom > bounds("bottom").top }
        rule.onNodeWithTag("row$hidden").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertBetweenTheBars("row$hidden")

        jumpTo(10)
        val above = 9
        rule.runOnIdle { runBlocking { scroll.scrollToItem(above, 60) } }
        assertTrue(bounds("row$above").top < bounds("top").bottom)
        rule.onNodeWithTag("row$above").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertBetweenTheBars("row$above")
    }

    /** TalkBack lit un élément caché comme s'il se voyait : la liste s'arrête alors aux barres. */
    @Test
    fun touchExplorationKeepsTheListBetweenTheBars() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setTouchExplorationEnabled(true)
        show()
        assertEquals(bounds("top").bottom, bounds("list").top)
        assertEquals(bounds("bottom").top, bounds("list").bottom)
        shadowOf(manager).setTouchExplorationEnabled(false)
        rule.waitForIdle()
        assertEquals(0f, bounds("list").top)
    }

    /** Rouge sans mélange au bord de l'écran : le contenu s'y voit net, sans la bande. */
    private fun isBare(edge: String): Boolean {
        val image = rule.onNodeWithTag(edge).captureToImage().toPixelMap()
        val y = if (edge == "top") 2 else image.height - 3
        return image[image.width / 2, y] == Color.Red
    }

    /** À l'ouverture, la bande est là dès la première image : le contenu ne paraît jamais net sous une barre. */
    @Test
    fun theStripsAreThereOnTheFirstFrame() {
        rule.mainClock.autoAdvance = false
        scroll = LazyListState(firstVisibleItemIndex = 10)
        show()
        assertFalse(isBare("top"))
        assertFalse(isBare("bottom"))
    }

    /** La bande laisse transparaître le contenu : un aplat opaque passerait le test de lisibilité seul. */
    @Test
    fun bothStripsShowTheContentThroughTheirTint() {
        scroll = LazyListState(firstVisibleItemIndex = 10)
        show()
        for (edge in listOf("top", "bottom")) {
            val image = rule.onNodeWithTag(edge).captureToImage().toPixelMap()
            val y = if (edge == "top") image.height / 2 else image.height - 3
            val pixel = image[image.width / 2, y]
            assertTrue("$edge: $pixel", pixel.green > 0.5f && pixel.green < 0.98f)
        }
    }

    /** Même chose quand la liste se remplit après l'ouverture. */
    @Test
    fun theStripComesWithTheContent() {
        rows = 0
        show()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rows = ROWS
        repeat(FRAMES) {
            rule.mainClock.advanceTimeByFrame()
            assertFalse("image $it", isBare("bottom"))
        }
        rule.onNodeWithTag("row0").assertExists()
    }

    /** Au défilement, la bande du haut arrive en fondu. */
    @Test
    fun scrollingFadesTheStripIn() {
        show()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("list").performTouchInput {
            down(center)
            moveBy(Offset(0f, -viewConfiguration.touchSlop - 300f))
        }
        val reds =
            List(FRAMES) {
                rule.mainClock.advanceTimeByFrame()
                val image = rule.onNodeWithTag("top").captureToImage().toPixelMap()
                image[image.width / 2, 2].green
            }
        assertTrue("$reds", reds.any { it > 0f && it < reds.last() - 0.1f })
        assertTrue("$reds", reds.last() > 0.5f)
    }

    private companion object {
        const val FRAMES = 15
        const val ROWS = 30
    }
}
