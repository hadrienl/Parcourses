package fr.parcourses.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** Recadrage au doigt (#423) : gestes, actions de TalkBack, et image gardée identique au cadre affiché. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class RecipePhotoCropScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private var saved: Pair<Bitmap, RecipePhotoCropArea>? = null
    private var closed = false
    private val canvas get() = rule.onNodeWithTag("recipePhotoCrop")

    private fun show(
        image: Bitmap,
        area: RecipePhotoCropArea? = null,
        fontScale: Float = 1f,
    ) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ParcoursesTheme {
                    RecipePhotoCrop(image, area, close = { closed = true }) { bitmap, kept -> saved = bitmap to kept }
                }
            }
        }
        rule.waitForIdle()
    }

    /** Gauche, droite, haut et bas du cadre, en pour cent de la photo, tels que TalkBack les lit. */
    private fun sides(): List<Int> {
        rule.waitForIdle()
        val value = canvas.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        return Regex("\\d+").findAll(value).map { it.value.toInt() }.toList()
    }

    private fun pinchOut(factor: Float) =
        canvas.performTouchInput {
            val near = Offset(100f, 0f)
            pinch(center - near, center - near * factor, center + near, center + near * factor)
        }

    private fun act(label: String) {
        val actions = canvas.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle { assertTrue(actions.first { it.label == label }.action()) }
    }

    @Test
    fun pinchDragAndCornerFollowTheFingers() {
        show(grid(1600, 1200))
        assertEquals(listOf(0, 100, 0, 100), sides())
        rule.onAllNodes(hasScrollAction()).assertCountEquals(0)
        rule.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(1f, 1f..4f))).assertCountEquals(0)

        pinchOut(2f)
        val zoomed = sides()
        assertEquals(50, zoomed[1] - zoomed[0], 3)
        assertEquals(50, zoomed[3] - zoomed[2], 3)

        canvas.performTouchInput { swipe(center, center + Offset(100f, 0f)) }
        assertTrue("${sides()}", sides()[0] < zoomed[0])
        repeat(4) { canvas.performTouchInput { swipe(center, center + Offset(450f, 600f)) } }
        val corner = sides()
        assertEquals(listOf(0, 0), listOf(corner[0], corner[2]))
        assertEquals(50, corner[1], 3)

        // Coin en bas à droite du cadre 4:3, centré à 32 dp des côtés.
        canvas.performTouchInput {
            val half = Offset(width / 2f - 32 * density, (width / 2f - 32 * density) * 3 / 4)
            swipe(center + half, center + half - Offset(half.x, half.y / 2))
        }
        val resized = sides()
        assertEquals(listOf(0, 0), listOf(resized[0], resized[2]))
        assertEquals(corner[1] / 2, resized[1], 2)
        assertEquals(corner[3] * 3 / 4, resized[3], 2)

        rule.onNodeWithText("Terminé").performClick()
        val (bitmap, area) = requireNotNull(saved)
        assertEquals(area.width.roundToInt(), bitmap.width, 1)
        assertEquals(area.height.roundToInt(), bitmap.height, 1)
    }

    @Test
    fun opensOnTheCurrentAreaAndCancels() {
        show(grid(1600, 1200), RecipePhotoCropArea(400.0, 300.0, 800.0, 300.0))
        assertEquals(listOf(25, 75, 25, 50), sides())
        pinchOut(2f)
        rule.onNodeWithText("Annuler").performClick()
        assertTrue(closed)
        assertEquals(null, saved)
    }

    @Test
    fun theActionsOfTalkBackZoomAndMove() {
        show(grid(1600, 1200))
        act("Agrandir la photo")
        assertEquals(listOf(10, 90, 10, 90), sides())
        act("Déplacer le cadre à gauche")
        assertEquals(listOf(0, 80, 10, 90), sides())
        act("Déplacer le cadre à droite")
        act("Déplacer le cadre vers le haut")
        assertEquals(listOf(16, 96, 0, 80), sides())
        act("Déplacer le cadre vers le bas")
        assertEquals(listOf(16, 96, 16, 96), sides())
        act("Réduire la photo")
        assertEquals(listOf(0, 100, 0, 100), sides())
    }

    @Test
    fun keepsWhatALandscapeFrameShows() = keepsExactlyWhatTheFrameShows(1600, 1200)

    @Test
    fun keepsWhatAPortraitFrameShows() = keepsExactlyWhatTheFrameShows(900, 2000)

    @Test
    fun keepsWhatAPanoramaFrameShows() = keepsExactlyWhatTheFrameShows(3000, 400)

    @Test
    fun keepsWhatASmallPhotoFrameShows() = keepsExactlyWhatTheFrameShows(60, 45)

    /** En très grand texte ; mêmes couleurs, point par point, dans le cadre affiché et dans l'image gardée. */
    private fun keepsExactlyWhatTheFrameShows(
        width: Int,
        height: Int,
    ) {
        val image = grid(width, height)
        val kept =
            RecipePhotoCropArea
                .whole(image.photoSize)
                .zoomed(1.7, 0.8, 0.3)
                .resized(setOf(RecipePhotoCropEdge.Left), width * 0.07, 0.0, image.photoSize)
                .settled(image.photoSize)
        show(image, kept, fontScale = 2f)
        rule.onNodeWithText("Annuler").assertIsDisplayed()
        rule.onNodeWithText("Terminé").assertIsDisplayed()
        val shown = canvas.captureToImage().asAndroidBitmap()
        val margin = with(rule.density) { 32f * density }.toDouble()
        val frame = RecipePhotoCropLayout.fitting(kept, shown.photoSize, margin).frame(kept)
        rule.onNodeWithText("Terminé").performClick()
        val result = requireNotNull(saved).first
        var compared = 0
        for (column in 0 until 20) {
            for (row in 0 until 20) {
                val u = (column + 0.5) / 20
                val v = (row + 0.5) / 20
                // À la limite de deux cases, le lissage de l'affichage mélange leurs couleurs.
                val cells = listOf((kept.x + u * kept.width) / width * 10, (kept.y + v * kept.height) / height * 10)
                if (cells.any { abs(it.roundToInt() - it) < 0.25 }) continue
                val on = shown.getPixel((frame.x + u * frame.width).toInt(), (frame.y + v * frame.height).toInt())
                val expected = result.getPixel((u * result.width).toInt(), (v * result.height).toInt())
                assertEquals("rouge en $u, $v", Color.red(expected), Color.red(on), 4)
                assertEquals("vert en $u, $v", Color.green(expected), Color.green(on), 4)
                compared++
            }
        }
        assertTrue("$compared points comparés", compared > 40)
    }

    private fun assertEquals(
        expected: Int,
        actual: Int,
        tolerance: Int,
    ) = assertEquals("", expected, actual, tolerance)

    private fun assertEquals(
        message: String,
        expected: Int,
        actual: Int,
        tolerance: Int,
    ) = assertEquals(message, expected.toDouble(), actual.toDouble(), tolerance.toDouble())

    /** Dix cases sur dix, chacune de sa couleur : rouge de gauche à droite, vert de haut en bas. */
    private fun grid(
        width: Int,
        height: Int,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for (column in 0 until 10) {
            for (row in 0 until 10) {
                val paint = Paint().apply { color = Color.rgb(25 + column * 20, 25 + row * 20, 128) }
                val left = width * column / 10f
                val top = height * row / 10f
                canvas.drawRect(left, top, left + width / 10f, top + height / 10f, paint)
            }
        }
        return bitmap
    }
}
