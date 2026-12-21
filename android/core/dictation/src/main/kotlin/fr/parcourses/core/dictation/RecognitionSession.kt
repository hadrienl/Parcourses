package fr.parcourses.core.dictation

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.channels.Channel
import java.io.IOException

/**
 * Une écoute avec `SpeechRecognizer` (#166). Le service termine de lui-même après une courte pause, alors que la règle
 * de l'app est de 2 s de silence ([DictationTiming]) : l'écoute reprend donc aussitôt, et les phrases s'ajoutent les
 * unes aux autres, jusqu'à [stop]. Une pause de cette longueur sépare deux articles : elle devient une virgule.
 */
@Suppress("TooManyFunctions") // Neuf viennent de `RecognitionListener`.
internal class RecognitionSession(
    context: Context,
    private val recognizer: SpeechRecognizer,
    intent: Intent,
) : RecognitionListener {
    val events = Channel<SpeechEvent>(Channel.UNLIMITED)

    private val intent = intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).withPunctuation()
    private val handler = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)

    /** La musique se tait pendant l'écoute, puis reprend. */
    private val focus =
        AudioFocusRequest
            .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            ).build()

    private var settled = ""
    private var volatile = ""

    /** Le service écoute, ou va le faire ; faux entre deux phrases. */
    private var isRunning = false
    private var isStopping = false
    private var isReleased = false

    /** Reprises de suite sans que le micro se soit ouvert : au-delà de [MAX_FAILURES], le service ne répond plus. */
    private var failures = 0

    fun open() {
        audio?.requestAudioFocus(focus)
        recognizer.setRecognitionListener(this)
        listen()
    }

    private fun listen() {
        isRunning = true
        recognizer.startListening(intent)
    }

    fun stop() {
        if (isStopping || isReleased) return
        isStopping = true
        if (!isRunning) {
            finish()
            return
        }
        recognizer.stopListening()
        // Un service muet ne retient pas le panneau : ce qui a été entendu suffit.
        handler.postDelayed({ finish() }, STOP_TIMEOUT_MS)
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        handler.removeCallbacksAndMessages(null)
        recognizer.cancel()
        recognizer.destroy()
        audio?.abandonAudioFocusRequest(focus)
        events.close()
    }

    /** Fin du flux ; [error] : écoute interrompue. Le texte déjà entendu est rendu dans tous les cas. */
    private fun finish(error: Exception? = null) {
        handler.removeCallbacksAndMessages(null)
        settle(volatile)
        events.close(error)
    }

    private fun settle(text: String) {
        volatile = ""
        val phrase = text.trim()
        if (phrase.isNotEmpty()) {
            settled =
                when {
                    settled.isEmpty() -> phrase
                    settled.last() in PUNCTUATION -> "$settled $phrase"
                    else -> "$settled, $phrase"
                }
        }
        events.trySend(SpeechEvent.Transcript(settled, ""))
    }

    /** Phrase finie : fin de l'écoute demandée, ou reprise. */
    private fun phraseEnded() {
        isRunning = false
        if (isStopping) finish() else handler.postDelayed(::listen, RESUME_DELAY_MS * (failures + 1))
    }

    override fun onReadyForSpeech(params: Bundle?) {
        failures = 0
    }

    override fun onBeginningOfSpeech() = Unit

    override fun onRmsChanged(rmsdB: Float) {
        events.trySend(SpeechEvent.Level(((rmsdB - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)))
    }

    override fun onBufferReceived(buffer: ByteArray?) = Unit

    override fun onEndOfSpeech() = Unit

    override fun onPartialResults(partialResults: Bundle?) {
        val text = partialResults.text()
        if (text.isEmpty() || isReleased) return
        volatile = text
        events.trySend(SpeechEvent.Transcript(settled, volatile))
    }

    override fun onResults(results: Bundle?) {
        if (isReleased) return
        settle(results.text().ifEmpty { volatile })
        phraseEnded()
    }

    override fun onError(error: Int) {
        if (isReleased) return
        settle(volatile)
        failures++
        if (isStopping || (error in RESUMABLE && failures <= MAX_FAILURES)) {
            phraseEnded()
        } else {
            val message = "Reconnaissance vocale : erreur $error"
            finish(if (error in LANGUAGE) LanguageUnavailableException(message) else IOException(message))
        }
    }

    override fun onEvent(
        eventType: Int,
        params: Bundle?,
    ) = Unit

    private companion object {
        /** Rien compris, silence, ou service encore occupé par la phrase précédente : l'écoute reprend. */
        val RESUMABLE =
            setOf(
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_CLIENT,
            )
        val LANGUAGE =
            setOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        const val MAX_FAILURES = 5
        const val RESUME_DELAY_MS = 50L
        const val STOP_TIMEOUT_MS = 2_000L
        const val PUNCTUATION = ",;.!?"

        /** Plage usuelle de `onRmsChanged`, en décibels. */
        const val MIN_DB = -2f
        const val MAX_DB = 10f

        fun Bundle?.text(): String =
            this
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
                .trim()

        /** Ponctuation demandée au service (Android 13+) : « du lait, du pain » se découpe mieux. */
        fun Intent.withPunctuation(): Intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY)
                    .putExtra(RecognizerIntent.EXTRA_HIDE_PARTIAL_TRAILING_PUNCTUATION, true)
            } else {
                this
            }
    }
}
