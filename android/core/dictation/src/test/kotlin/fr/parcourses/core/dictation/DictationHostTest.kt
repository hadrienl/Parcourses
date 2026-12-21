package fr.parcourses.core.dictation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.data.EntryAnalyzer
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.dictation.ScriptedTranscription.Script
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Panneau de dictée à l'écran, avec le faux moteur. */
@RunWith(AndroidJUnit4::class)
class DictationHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val added = mutableListOf<AnalyzedEntry>()
    private var blocked by mutableStateOf(false)
    private var behind = 0
    private lateinit var dictation: ScreenDictation

    private fun show(script: Script) {
        val scope = MainScope()
        val center = DictationCenter(ScriptedTranscription(script, scope), scope = scope)
        runBlocking { center.refresh() }
        dictation = ScreenDictation(center, EntryAnalyzer()) { emptyList() }
        compose.setContent {
            ParcoursesTheme {
                Box {
                    Column {
                        Button(onClick = { behind++ }) { Text("Derrière") }
                        DictateButton(dictation::dictate, Modifier)
                    }
                    DictationHost(dictation, blocked) { entries ->
                        added += entries
                        entries.size
                    }
                }
            }
        }
        compose.onNodeWithTag(TAG_DICTATE).performClick()
    }

    private fun waitFor(tag: String) =
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun waitGone(tag: String) =
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    @Test
    fun `relire, retirer, puis ajouter, la liste derrière reste utilisable`() {
        show(Script.Says("du lait, trois yaourts et du pain"))
        waitFor(TAG_TRANSCRIPT)
        compose.onNodeWithText("Derrière").performClick()
        assertEquals(1, behind)
        compose.onNodeWithTag(TAG_DONE).performClick()
        waitFor(TAG_ADD)
        compose.onNodeWithTag(TAG_TITLE).assertTextEquals("3 articles proposés")
        assertTrue(added.isEmpty())
        compose.onAllNodesWithTag(TAG_REMOVE).onFirst().performClick()
        compose.onNodeWithTag(TAG_ADD).assertTextEquals("Ajouter 2 articles").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag(TAG_ADD).performClick()
        waitGone(TAG_PANEL)
        assertEquals(2, added.size)
        assertEquals("3", added[0].quantity)
    }

    @Test
    fun `un toucher juste à l'arrivée de la relecture n'ajoute rien`() {
        show(Script.Says("du lait"))
        waitFor(TAG_TRANSCRIPT)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAG_DONE).performClick()
        compose.waitUntil(WAIT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithTag(TAG_ADD).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TAG_ADD).performClick()
        compose.mainClock.advanceTimeBy(100)
        assertTrue(added.isEmpty())
        assertEquals(false, dictation.model?.isClosed)
    }

    @Test
    fun `les lignes ont leurs actions TalkBack`() {
        show(Script.Says("du lait"))
        waitFor(TAG_ENTRY)
        compose.onNodeWithTag(TAG_ENTRY).assert(
            SemanticsMatcher("Modifier et Retirer") { node ->
                node.config[SemanticsActions.CustomActions].map { it.label } == listOf("Modifier", "Retirer")
            },
        )
    }

    @Test
    fun `glisser vers le bas annule`() {
        show(Script.Says("du lait"))
        waitFor(TAG_ADD)
        compose.onNodeWithTag(TAG_TITLE).performTouchInput { swipeDown(startY = 0f, endY = 2_000f) }
        waitGone(TAG_PANEL)
        assertTrue(added.isEmpty())
    }

    @Test
    fun `Retour annule, une autre feuille aussi`() {
        show(Script.Says("du lait"))
        waitFor(TAG_ADD)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitGone(TAG_PANEL)

        compose.onNodeWithTag(TAG_DICTATE).performClick()
        waitFor(TAG_PANEL)
        blocked = true
        waitGone(TAG_PANEL)
        assertTrue(added.isEmpty())
    }

    @Test
    fun `sans réseau, Ouvrir le clavier rend la main au champ`() {
        show(Script.Offline)
        waitFor(TAG_KEYBOARD)
        compose.onNodeWithTag(TAG_KEYBOARD).performClick()
        waitGone(TAG_PANEL)
        assertTrue(dictation.wantsKeyboard)
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
