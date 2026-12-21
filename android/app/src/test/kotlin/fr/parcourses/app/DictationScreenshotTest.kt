package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import fr.parcourses.core.data.EntryAnalyzer
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.dictation.DictationCenter
import fr.parcourses.core.dictation.ScreenDictation
import fr.parcourses.core.dictation.ScriptedTranscription
import fr.parcourses.core.dictation.ScriptedTranscription.Script
import fr.parcourses.core.dictation.TAG_ADD
import fr.parcourses.core.dictation.TAG_DICTATE
import fr.parcourses.core.dictation.TAG_DONE
import fr.parcourses.core.dictation.TAG_KEYBOARD
import fr.parcourses.core.dictation.TAG_TRANSCRIPT
import fr.parcourses.feature.lists.ItemRow
import fr.parcourses.feature.lists.ItemSection
import fr.parcourses.feature.lists.ListDetailScreen
import fr.parcourses.feature.lists.ListDetailUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Captures de référence de la dictée (#166) : micro dans le champ, écoute, relecture et message, dans l'écran Liste, en
 * clair, en sombre et avec la police à 200 %. Même fonctionnement que [ScreenshotTest].
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
@OptIn(ExperimentalRoborazziApi::class)
class DictationScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val state =
        ListDetailUiState(
            name = "Courses de la semaine",
            sections =
                listOf(
                    ItemSection(
                        "produce",
                        "Fruits et légumes",
                        listOf(
                            ItemRow("1", "Tomates", "6", "produce", "tomates", false),
                            ItemRow("2", "Basilic", "1", "produce", "basilic", false),
                        ),
                    ),
                ),
            isLoaded = true,
        )

    private fun show(
        script: Script,
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) {
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val center = DictationCenter(ScriptedTranscription(script, scope), scope = scope)
        runBlocking { center.refresh() }
        val dictation = ScreenDictation(center, EntryAnalyzer()) { emptyList() }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ParcoursesTheme(darkTheme = dark) {
                    ListDetailScreen(
                        state,
                        TextFieldState(),
                        {},
                        {},
                        {},
                        {},
                        {},
                        {},
                        onStartShopping = {},
                        dictation = dictation,
                    )
                }
            }
        }
    }

    private fun waitFor(tag: String) {
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    private fun review(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) {
        show(Script.Says(PHRASE), dark, fontScale)
        rule.onNodeWithTag(TAG_DICTATE).performClick()
        waitFor(TAG_TRANSCRIPT)
        rule.onNodeWithTag(TAG_DONE).performClick()
        waitFor(TAG_ADD)
        capture(name)
    }

    @Test
    fun buttonLight() {
        show(Script.Says(PHRASE))
        waitFor(TAG_DICTATE)
        capture("dictation-button-light")
    }

    /** Écoute avant le premier mot : aucun texte ni niveau qui bouge. */
    @Test
    fun listeningLight() {
        show(Script.Says(""))
        rule.onNodeWithTag(TAG_DICTATE).performClick()
        waitFor(TAG_DONE)
        capture("dictation-listening-light")
    }

    @Test
    fun reviewLight() = review("dictation-review-light")

    @Test
    fun reviewDark() = review("dictation-review-dark", dark = true)

    @Test
    fun reviewLarge() = review("dictation-review-200", fontScale = 2f)

    @Test
    fun offlineLight() {
        show(Script.Offline)
        rule.onNodeWithTag(TAG_DICTATE).performClick()
        waitFor(TAG_KEYBOARD)
        capture("dictation-offline-light")
    }

    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    private companion object {
        const val SETTLE_MS = 1_000L
        const val PHRASE = "du lait, trois yaourts nature et du pain de campagne"
        const val WAIT_MS = 10_000L
    }
}
