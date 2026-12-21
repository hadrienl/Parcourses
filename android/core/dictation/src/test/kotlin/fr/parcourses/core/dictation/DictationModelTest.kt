package fr.parcourses.core.dictation

import fr.parcourses.core.data.EntryAnalyzer
import fr.parcourses.core.data.ItemEdit
import fr.parcourses.core.dictation.DictationModel.Phase
import fr.parcourses.core.dictation.ScriptedTranscription.Script
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** Écoute, relecture et fermetures (#166), mêmes cas que `DictationTests` d'iOS. */
@OptIn(ExperimentalCoroutinesApi::class)
class DictationModelTest {
    private lateinit var engine: ScriptedTranscription

    private suspend fun TestScope.center(
        script: Script,
        hasSystemDialog: Boolean = false,
        granted: Boolean = true,
        touchExploring: Boolean = false,
    ): DictationCenter {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        engine = ScriptedTranscription(script, scope, hasSystemDialog, granted)
        return DictationCenter(
            engine,
            scope = scope,
            computation = dispatcher,
            isTouchExploring = { touchExploring },
        ).also { it.refresh() }
    }

    private fun DictationCenter.model(known: List<String> = emptyList()): DictationModel =
        checkNotNull(makeModel(ANALYZER) { known })

    private fun DictationModel.labels() = entries.map { it.entry.label to it.entry.quantity }

    @Test
    fun `une phrase devient des articles à relire, rien n'est ajouté avant confirmation`() =
        runTest {
            val model = center(Script.Says("du lait, trois yaourts et du pain")).model(listOf("Beurre"))
            model.start()
            advanceTimeBy(200)
            assertEquals(Phase.Listening, model.phase)
            assertTrue(model.isPresented)
            assertTrue(engine.isOpen)
            assertEquals(listOf("Beurre"), engine.contextualStrings)

            // Silence : l'écoute s'arrête seule.
            advanceUntilIdle()
            assertEquals(Phase.Review, model.phase)
            assertFalse(engine.isOpen)
            assertEquals("du lait, trois yaourts et du pain", model.heard)
            assertEquals(3, model.entries.size)
            assertEquals("3", model.labels()[1].second)

            assertEquals(3, model.confirm().size)
            assertTrue(model.isClosed)
            assertTrue("une seule fois", model.confirm().isEmpty())
        }

    @Test
    fun `l'écoute s'arrête 2 s après le dernier mot`() =
        runTest {
            val model = center(Script.Says("lait")).model()
            model.start()
            advanceTimeBy(80 + 1_990)
            assertEquals(Phase.Listening, model.phase)
            advanceTimeBy(50)
            runCurrent()
            assertEquals(Phase.Review, model.phase)
        }

    @Test
    fun `Terminé avant l'ouverture du micro est honoré`() =
        runTest {
            val model = center(Script.Says("lait"), touchExploring = true).model()
            model.start()
            runCurrent()
            model.finishListening()
            advanceUntilIdle()
            assertEquals("micro jamais ouvert", 0, engine.starts)
            assertEquals(Phase.NothingHeard, model.phase)
        }

    @Test
    fun `annuler pendant le démarrage rend le micro`() =
        runTest {
            val model = center(Script.Says("lait")).model()
            engine.startDelay = 1.seconds
            model.start()
            advanceTimeBy(100)
            model.cancel()
            advanceUntilIdle()
            assertTrue(model.isClosed)
            assertFalse(engine.isOpen)
            assertTrue(model.entries.isEmpty())
        }

    @Test
    fun `une nouvelle écoute attend que la précédente ait rendu le moteur`() =
        runTest {
            val center = center(Script.Says("lait"))
            engine.startDelay = 1.seconds
            val first = center.model()
            first.start()
            advanceTimeBy(100)
            first.cancel()
            val second = center.model()
            second.start()
            advanceUntilIdle()
            assertEquals(Phase.Review, second.phase)
            assertEquals(1, second.entries.size)
        }

    @Test
    fun `rien entendu, puis Réessayer rouvre l'écoute`() =
        runTest {
            val model = center(Script.Nothing).model()
            model.start()
            advanceUntilIdle()
            assertEquals(Phase.NothingHeard, model.phase)
            assertFalse(model.isClosed)
            model.start()
            advanceUntilIdle()
            assertEquals(2, engine.starts)
        }

    @Test
    fun `une écoute coupée passe en relecture avec ce qui a été entendu`() =
        runTest {
            val model = center(Script.Interrupted("lait et beurre")).model()
            model.start()
            advanceUntilIdle()
            assertEquals(Phase.Review, model.phase)
            assertEquals(2, model.entries.size)
        }

    @Test
    fun `corriger reclasse, retirer le dernier ferme sans rien ajouter`() =
        runTest {
            val model = center(Script.Says("lait et beurre")).model()
            model.start()
            advanceUntilIdle()
            val (first, second) = model.entries
            model.apply(ItemEdit(label = "Shampoing", quantity = "2", changesQuantity = true), first.id)
            assertEquals("Shampoing" to "2", model.labels()[0])
            assertFalse(model.entries[0].entry.categoryId == first.entry.categoryId)
            assertEquals("Shampoing, 2", model.entries[0].accessibilityLabel)

            model.remove(first.id)
            assertFalse(model.isClosed)
            model.remove(second.id)
            assertTrue(model.isClosed)
            assertTrue(model.confirm().isEmpty())
        }

    @Test
    fun `modèle téléchargé une fois, puis écoute`() =
        runTest {
            val model = center(Script.Download("lait")).model()
            model.start()
            advanceTimeBy(100)
            assertEquals(Phase.Preparing, model.phase)
            assertFalse(model.canUseSystemDialog)
            advanceUntilIdle()
            assertEquals(Phase.Review, model.phase)
        }

    @Test
    fun `sans réseau, le clavier reste`() =
        runTest {
            val model = center(Script.Offline).model()
            model.start()
            advanceUntilIdle()
            assertEquals(Phase.Offline, model.phase)
            assertEquals(0, engine.starts)
        }

    @Test
    fun `téléchargement en échec, la dictée du système reste proposée`() =
        runTest {
            val model = center(Script.Offline, hasSystemDialog = true).model()
            model.start()
            advanceUntilIdle()
            assertEquals(Phase.Offline, model.phase)
            model.startWithSystemDialog()
            runCurrent()
            assertEquals(DictationRequest.SystemDialog, model.requests.first())
            model.answerSystemDialog("du lait")
            advanceUntilIdle()
            assertEquals(Phase.Review, model.phase)
        }

    @Test
    fun `derrière une autre app, le micro attend le retour`() =
        runTest {
            val model = center(Script.Download("lait")).model()
            model.start()
            advanceTimeBy(100)
            model.enterBackground()
            advanceUntilIdle()
            assertEquals(Phase.Preparing, model.phase)
            assertEquals(0, engine.starts)
            model.enterForeground()
            advanceTimeBy(200)
            assertEquals(Phase.Listening, model.phase)
            model.enterBackground()
            advanceUntilIdle()
            assertEquals(Phase.Review, model.phase)
        }

    @Test
    fun `Dicter maintenant pendant le téléchargement passe par la dictée du système`() =
        runTest {
            val model = center(Script.Download("jamais dit"), hasSystemDialog = true).model(listOf("Beurre"))
            model.start()
            advanceTimeBy(100)
            assertTrue(model.canUseSystemDialog)
            model.startWithSystemDialog()
            runCurrent()
            assertEquals(Phase.SystemDialog, model.phase)
            assertFalse("rien par-dessus la fenêtre du système", model.isPresented)
            assertEquals(DictationRequest.SystemDialog, model.requests.first())
            model.answerSystemDialog("deux baguettes et du lait")
            advanceUntilIdle()
            assertEquals(Phase.Review, model.phase)
            assertTrue(model.isPresented)
            assertEquals(2, model.entries.size)
            assertEquals("notre micro n'a jamais été ouvert", 0, engine.starts)
        }

    @Test
    fun `sans modèle, dictée du système sans demander le micro, fermée, elle n'ajoute rien`() =
        runTest {
            val model = center(Script.Unsupported, hasSystemDialog = true, granted = false).model()
            model.start()
            runCurrent()
            assertEquals(DictationRequest.SystemDialog, model.requests.first())
            model.answerSystemDialog(null)
            advanceUntilIdle()
            assertTrue(model.isClosed)
        }

    @Test
    fun `micro refusé`() =
        runTest {
            val model = center(Script.Says("lait"), granted = false).model()
            model.start()
            runCurrent()
            assertEquals(DictationRequest.Microphone(explained = false), model.requests.first())
            model.answerMicrophone(MicrophoneAnswer.Denied)
            advanceUntilIdle()
            assertEquals(Phase.Denied, model.phase)
            assertEquals(0, engine.starts)
        }

    @Test
    fun `déjà refusé une fois, l'explication vient avant la nouvelle demande`() =
        runTest {
            val model = center(Script.Says("lait"), granted = false).model()
            model.start()
            runCurrent()
            model.requests.first()
            model.answerMicrophone(MicrophoneAnswer.NeedsExplanation)
            runCurrent()
            assertEquals(Phase.Explaining, model.phase)
            model.acceptExplanation()
            runCurrent()
            assertEquals(DictationRequest.Microphone(explained = true), model.requests.first())
            model.answerMicrophone(MicrophoneAnswer.Granted)
            advanceUntilIdle()
            assertEquals(Phase.Review, model.phase)
        }

    @Test
    fun `pas de micro sur un appareil qui ne sait pas dicter en français`() =
        runTest {
            val none = center(Script.Unsupported)
            assertFalse(none.isAvailable)
            assertNull(none.makeModel(ANALYZER) { emptyList() })
            val system = center(Script.Unsupported, hasSystemDialog = true)
            assertTrue(system.isAvailable)
            assertNotNull(system.makeModel(ANALYZER) { emptyList() })
        }

    private companion object {
        val ANALYZER = EntryAnalyzer()
    }
}
