package fr.parcourses.core.dictation

import kotlinx.coroutines.flow.Flow
import java.io.IOException

/** Ce que rend le moteur pendant l'écoute (#166). */
sealed interface SpeechEvent {
    /** Texte reconnu depuis le début : la partie arrêtée, puis la fin encore incertaine, moins marquée à l'écran. */
    data class Transcript(
        val settled: String,
        val volatile: String,
    ) : SpeechEvent

    /** Niveau sonore du micro, de 0 à 1. */
    data class Level(
        val level: Float,
    ) : SpeechEvent

    companion object {
        /** Texte complet, la fin incertaine comprise. */
        fun joined(
            settled: String,
            volatile: String,
        ): String = listOf(settled, volatile).map(String::trim).filter(String::isNotEmpty).joinToString(" ")
    }
}

/** Le modèle français annoncé par le service manque à l'écoute. */
class LanguageUnavailableException(
    message: String,
) : IOException(message)

/** Comment la reconnaissance du français peut se faire sur cet appareil. */
enum class SpeechPreparation {
    /** Modèle installé : écoute sur l'appareil. */
    Ready,

    /** Modèle à télécharger une fois (« Préparation de la dictée… »). */
    NeedsDownload,

    /** Le service ne répond qu'une fois le micro autorisé : à redemander ensuite. */
    NeedsMicrophone,

    /** Rien sur l'appareil : la dictée du système ([SystemDictation]), dans sa propre fenêtre. */
    SystemDialog,

    /** Aucune reconnaissance du français. */
    Unavailable,
}

/**
 * Moteur de reconnaissance vocale (#166, §11, même nom qu'iOS) : `SpeechRecognizer` sur l'appareil
 * ([DeviceTranscription]), ou un faux moteur qui « dit » une phrase donnée (`ScriptedTranscription`, debug seulement).
 * L'audio ne passe jamais par Parcourses. Fonctions à appeler sur le fil principal.
 */
interface SpeechTranscription {
    /** Une activité du système sait dicter : le repli de §3.2, sans autorisation du micro pour l'app. */
    val hasSystemDialog: Boolean

    val isMicrophoneGranted: Boolean

    /** Le français peut être dicté ici, d'une façon ou d'une autre : décide de l'affichage du micro. */
    suspend fun isSupported(): Boolean = hasSystemDialog || preparation() != SpeechPreparation.Unavailable

    suspend fun preparation(): SpeechPreparation

    /** Télécharge le modèle français. Échoue sans réseau. */
    suspend fun install()

    /** Ouvre le micro. Le flux se termine après [stop], une fois le dernier texte arrêté rendu. */
    suspend fun start(contextualStrings: List<String>): Flow<SpeechEvent>

    /** Fin de l'écoute : la fin incertaine est arrêtée, puis le flux se termine. */
    fun stop()

    /** Micro rendu, flux terminé sans attendre le texte. Sans effet s'il l'est déjà. */
    fun release()
}
