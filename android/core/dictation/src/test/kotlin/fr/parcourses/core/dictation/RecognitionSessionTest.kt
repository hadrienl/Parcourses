package fr.parcourses.core.dictation

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** Écoute continue sur `SpeechRecognizer`, et dictée du système : rien n'écoute en vrai, Robolectric joue le service. */
@RunWith(AndroidJUnit4::class)
class RecognitionSessionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var recognizer: SpeechRecognizer
    private lateinit var session: RecognitionSession

    @Before
    fun setUp() {
        recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        session = RecognitionSession(context, recognizer, recognitionIntent(FRENCH, listOf("Beurre")))
        session.open()
        idle()
    }

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun text(value: String) =
        Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(value)) }

    private fun transcripts(): List<SpeechEvent.Transcript> =
        generateSequence { session.events.tryReceive().getOrNull() }.filterIsInstance<SpeechEvent.Transcript>().toList()

    private val isClosed get() = session.events.tryReceive().isClosed

    @Test
    fun `deux phrases séparées par une pause s'ajoutent, avec une virgule`() {
        session.onPartialResults(text("du"))
        session.onResults(text("du lait"))
        idle(100)
        session.onPartialResults(text("trois yaourts"))
        assertEquals(SpeechEvent.Transcript("du lait", "trois yaourts"), transcripts().last())
        session.stop()
        session.onResults(text("trois yaourts"))
        assertEquals(SpeechEvent.Transcript("du lait, trois yaourts", ""), transcripts().last())
        assertTrue(isClosed)
    }

    @Test
    fun `un silence relance l'écoute, le texte incertain est gardé`() {
        session.onPartialResults(text("du lait"))
        session.onError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(SpeechEvent.Transcript("du lait", ""), transcripts().last())
        assertTrue("le flux continue", !isClosed)
    }

    @Test
    fun `une panne termine le flux avec ce qui a été entendu`() {
        session.onPartialResults(text("du lait"))
        session.onError(SpeechRecognizer.ERROR_AUDIO)
        assertEquals(SpeechEvent.Transcript("du lait", ""), transcripts().last())
        assertNotNull(session.events.tryReceive().exceptionOrNull())
    }

    @Test
    fun `un modèle français absent est distingué d'un silence`() {
        session.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        transcripts()
        assertTrue(session.events.tryReceive().exceptionOrNull() is LanguageUnavailableException)
    }

    @Test
    fun `un service muet ne retient pas la fin`() {
        session.onPartialResults(text("du lait"))
        session.stop()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals("du lait", transcripts().last().settled)
        assertTrue(isClosed)
    }

    @Test
    fun `un service en échec répété finit par s'arrêter`() {
        repeat(6) {
            session.onError(SpeechRecognizer.ERROR_CLIENT)
            idle(1_000)
        }
        transcripts()
        assertTrue(isClosed)
    }

    @Test
    fun `seule la reconnaissance sur l'appareil reçoit les libellés connus`() {
        val intent = SystemDictation().createIntent(context, Unit)
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, intent.action)
        assertEquals("fr-FR", intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertNull(intent.getStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS))
        val onDevice = recognitionIntent(FRENCH, List(300) { "Article $it" })
        assertEquals(100, onDevice.getStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS)?.size)
    }

    @Test
    fun `réponse de la dictée du système`() {
        val contract = SystemDictation()
        val heard = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("du lait"))
        assertEquals("du lait", contract.parseResult(Activity.RESULT_OK, heard))
        assertEquals("", contract.parseResult(RecognizerIntent.RESULT_NO_MATCH, null))
        assertNull(contract.parseResult(Activity.RESULT_CANCELED, null))
    }
}
