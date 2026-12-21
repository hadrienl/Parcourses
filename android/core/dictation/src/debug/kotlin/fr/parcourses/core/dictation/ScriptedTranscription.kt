package fr.parcourses.core.dictation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Faux moteur (#166, §11, même nom qu'iOS) : il « dit » une phrase donnée, un mot à la fois, sans micro ni modèle.
 * Tests seulement : absent de la release.
 */
class ScriptedTranscription(
    private val script: Script,
    private val scope: CoroutineScope,
    override val hasSystemDialog: Boolean = false,
    override var isMicrophoneGranted: Boolean = true,
    private val wordDelay: Duration = 80.milliseconds,
    private val installDelay: Duration = 600.milliseconds,
) : SpeechTranscription {
    sealed interface Script {
        /** Une phrase, dite mot à mot ; l'écoute attend ensuite [stop], comme un vrai micro. */
        data class Says(
            val text: String,
        ) : Script

        /** Le moteur s'arrête sans rien avoir entendu. */
        data object Nothing : Script

        /** L'écoute est coupée (appel) après la phrase. */
        data class Interrupted(
            val text: String,
        ) : Script

        /** Modèle à télécharger, puis la phrase. */
        data class Download(
            val text: String,
        ) : Script

        /** Modèle à télécharger, sans réseau. */
        data object Offline : Script

        /** Pas de français sur l'appareil. */
        data object Unsupported : Script
    }

    /** Durée du démarrage du moteur, pour les tests d'annulation. */
    var startDelay: Duration = Duration.ZERO

    /** Écoutes ouvertes. */
    var starts = 0
        private set
    var contextualStrings: List<String> = emptyList()
        private set

    /** Micro ouvert : ni arrêté ni rendu. */
    val isOpen: Boolean get() = events != null

    private var events: Channel<SpeechEvent>? = null
    private var speaking: Job? = null
    private val sentence: String =
        when (script) {
            is Script.Says -> script.text
            is Script.Interrupted -> script.text
            is Script.Download -> script.text
            else -> ""
        }

    override suspend fun preparation(): SpeechPreparation =
        when (script) {
            is Script.Download, Script.Offline -> {
                SpeechPreparation.NeedsDownload
            }

            Script.Unsupported -> {
                if (hasSystemDialog) SpeechPreparation.SystemDialog else SpeechPreparation.Unavailable
            }

            else -> {
                SpeechPreparation.Ready
            }
        }

    override suspend fun install() {
        delay(installDelay)
        if (script == Script.Offline) throw IOException("hors connexion")
    }

    override suspend fun start(contextualStrings: List<String>): Flow<SpeechEvent> {
        // Comme un moteur lent : une annulation pendant le démarrage ne l'interrompt pas.
        withContext(NonCancellable) { delay(startDelay) }
        starts++
        this.contextualStrings = contextualStrings
        val channel = Channel<SpeechEvent>(Channel.UNLIMITED)
        events = channel
        if (script == Script.Nothing) channel.close() else speaking = scope.launch { speak(channel) }
        return channel.receiveAsFlow()
    }

    private suspend fun speak(channel: Channel<SpeechEvent>) {
        val words = sentence.split(" ").filter(String::isNotEmpty)
        words.forEachIndexed { index, word ->
            delay(wordDelay)
            channel.trySend(SpeechEvent.Level(if (index % 2 == 0) LOUD else QUIET))
            // Le dernier mot reste incertain jusqu'au suivant.
            channel.trySend(SpeechEvent.Transcript(words.take(index).joinToString(" "), word))
        }
        if (script is Script.Interrupted) channel.close(IOException("coupé"))
    }

    override fun stop() {
        speaking?.cancel()
        events?.trySend(SpeechEvent.Transcript(sentence, ""))
        events?.close()
        events = null
    }

    override fun release() {
        speaking?.cancel()
        events?.close()
        events = null
    }

    private companion object {
        const val LOUD = 0.7f
        const val QUIET = 0.3f
    }
}
