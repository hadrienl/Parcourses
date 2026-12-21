package fr.parcourses.core.dictation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.speech.ModelDownloadListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Reconnaissance du français par l'appareil (#166, §3.2) : `SpeechRecognizer` sur l'appareil à partir d'Android 13 si
 * le modèle français y est ou peut s'y télécharger, sinon la dictée du système.
 */
class DeviceTranscription(
    context: Context,
) : SpeechTranscription {
    private val context = context.applicationContext
    private val executor = ContextCompat.getMainExecutor(this.context)
    private var session: RecognitionSession? = null

    /** Français de l'appareil : `fr-FR` de préférence, sinon celui qu'il propose (`fr-CA`…). */
    private var language = FRENCH

    override val hasSystemDialog: Boolean
        get() = recognitionIntent(FRENCH).resolveActivity(context.packageManager) != null

    override val isMicrophoneGranted: Boolean
        get() =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

    override suspend fun preparation(): SpeechPreparation {
        val onDevice =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) onDevicePreparation() else null
        return onDevice ?: if (hasSystemDialog) SpeechPreparation.SystemDialog else SpeechPreparation.Unavailable
    }

    /** `null` : pas de français sur l'appareil. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun onDevicePreparation(): SpeechPreparation? =
        when (val answer = support()) {
            is SupportAnswer.Languages -> {
                val installed = french(answer.support.installedOnDeviceLanguages)
                val available =
                    french(answer.support.pendingOnDeviceLanguages) ?: french(answer.support.supportedOnDeviceLanguages)
                (installed ?: available)?.let { language = it }
                when {
                    installed != null -> SpeechPreparation.Ready
                    available != null -> SpeechPreparation.NeedsDownload
                    else -> null
                }
            }

            is SupportAnswer.Failed -> {
                SpeechPreparation.NeedsMicrophone
                    .takeIf { answer.error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && !isMicrophoneGranted }
            }

            null -> {
                null
            }
        }

    private sealed interface SupportAnswer {
        class Languages(
            val support: RecognitionSupport,
        ) : SupportAnswer

        class Failed(
            val error: Int,
        ) : SupportAnswer
    }

    /** Langues du service de l'appareil ; `null` sans service, ou s'il ne répond pas. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun support(): SupportAnswer? =
        withRecognizer { recognizer ->
            val answer = CompletableDeferred<SupportAnswer>()
            recognizer.checkRecognitionSupport(
                recognitionIntent(FRENCH),
                executor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                        answer.complete(SupportAnswer.Languages(recognitionSupport))
                    }

                    override fun onError(error: Int) {
                        answer.complete(SupportAnswer.Failed(error))
                    }
                },
            )
            withTimeoutOrNull(SUPPORT_TIMEOUT) { answer.await() }
        }

    /** Un reconnaisseur le temps de [block] ; `null` si l'appareil n'en a pas. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun <T> withRecognizer(block: suspend (SpeechRecognizer) -> T): T? {
        val recognizer = onDeviceRecognizer() ?: return null
        return try {
            block(recognizer)
        } finally {
            recognizer.destroy()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun onDeviceRecognizer(): SpeechRecognizer? =
        try {
            if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                null
            }
        } catch (ignored: UnsupportedOperationException) {
            // Service retiré entre la question et la création.
            null
        }

    override suspend fun install() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) throw IOException("Pas de modèle avant Android 13")
        if (!isOnline()) throw IOException("Modèle français absent, pas de réseau")
        withTimeoutOrNull(INSTALL_TIMEOUT) { withRecognizer { download(it) } }
            ?: throw IOException("Modèle français non installé")
    }

    /**
     * Demande le modèle, puis attend qu'il soit installé. Android 13 ne prévient pas de la fin du téléchargement, et
     * un téléchargement déjà en cours n'a pas à être redemandé : l'état est relu régulièrement.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun download(recognizer: SpeechRecognizer) {
        val finished = CompletableDeferred<Unit>()
        val pending = (support() as? SupportAnswer.Languages)?.support?.pendingOnDeviceLanguages.orEmpty()
        val intent = recognitionIntent(language)
        if (french(pending) == null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                recognizer.triggerModelDownload(intent, executor, DownloadListener(finished))
            } else {
                recognizer.triggerModelDownload(intent)
            }
        }
        while (!finished.isCompleted && onDevicePreparation() != SpeechPreparation.Ready) {
            withTimeoutOrNull(INSTALL_POLL) { finished.await() }
        }
        if (finished.isCompleted) finished.await()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private class DownloadListener(
        private val finished: CompletableDeferred<Unit>,
    ) : ModelDownloadListener {
        override fun onProgress(completedPercent: Int) = Unit

        override fun onSuccess() {
            finished.complete(Unit)
        }

        // Remis à plus tard par le système : l'attente continue, « Dicter maintenant » reste proposé.
        override fun onScheduled() = Unit

        override fun onError(error: Int) {
            finished.completeExceptionally(IOException("Téléchargement du modèle : erreur $error"))
        }
    }

    private fun isOnline(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return manager
            .getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    override suspend fun start(contextualStrings: List<String>): Flow<SpeechEvent> {
        release()
        val recognizer =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) onDeviceRecognizer() else null
        val opened =
            RecognitionSession(
                context,
                recognizer ?: throw IOException("Pas de reconnaissance sur l'appareil"),
                recognitionIntent(language, contextualStrings),
            )
        session = opened
        opened.open()
        return opened.events.receiveAsFlow()
    }

    override fun stop() {
        session?.stop()
    }

    override fun release() {
        session?.release()
        session = null
    }

    private companion object {
        val SUPPORT_TIMEOUT = 3.seconds
        val INSTALL_POLL = 2.seconds
        val INSTALL_TIMEOUT = 5.minutes

        /** `fr-FR` si la liste l'a, sinon un autre français. Certains services écrivent `fr_FR`. */
        fun french(tags: List<String>): String? {
            val french = tags.filter { Locale.forLanguageTag(it.replace('_', '-')).language == Locale.FRENCH.language }
            return french.firstOrNull { it.replace('_', '-').equals(FRENCH, ignoreCase = true) } ?: french.firstOrNull()
        }
    }
}
