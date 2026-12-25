package fr.parcourses.core.dictation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.data.ItemEdit
import fr.parcourses.core.data.categoryOfLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** Article proposé par la dictée, en relecture : corrigible et retirable avant l'ajout (D1). */
@Immutable
data class DictatedEntry(
    val id: String,
    val entry: AnalyzedEntry,
) {
    /** « Yaourts nature, 3 », lu par TalkBack. */
    val accessibilityLabel: String get() = listOfNotNull(entry.label, entry.quantity).joinToString(", ")
}

/** Délais de l'écoute (#166, §7.2), mêmes valeurs qu'iOS. */
data class DictationTiming(
    /** Silence après le dernier mot : l'écoute s'arrête seule, sans viser de bouton (une main, §3.3). */
    val silence: Duration = 2.seconds,
    /** Rien entendu depuis l'ouverture du micro : « Je n'ai rien entendu. » */
    val initialSilence: Duration = 8.seconds,
    /** Écoute la plus longue. */
    val maximum: Duration = 30.seconds,
    /** TalkBack : sa voix ne doit pas finir dans le micro. « À l'écoute » est annoncé, puis le micro s'ouvre. */
    val talkBackPause: Duration = 1200.milliseconds,
)

/** Ce que le modèle demande à l'écran : seule une activité peut le faire. */
sealed interface DictationRequest {
    /** Autorisation du micro. [explained] : la personne vient de lire à quoi il sert. */
    data class Microphone(
        val explained: Boolean,
    ) : DictationRequest

    /** Dictée du système ([SystemDictation]). */
    data object SystemDialog : DictationRequest
}

enum class MicrophoneAnswer {
    Granted,
    Denied,

    /** Déjà refusé une fois : expliquer avant de redemander (§8.1). */
    NeedsExplanation,
}

/**
 * Écoute puis relecture des articles dictés (#166, D1), port de `DictationModel` d'iOS : rien n'est ajouté sans
 * « Ajouter N articles ». Vit sur le fil principal, dans la portée de [DictationCenter] : il survit à la rotation.
 */
@Stable
@Suppress("TooManyFunctions", "LongParameterList") // Machine d'états unique, comme sur iOS.
class DictationModel internal constructor(
    private val engine: SpeechTranscription,
    private val scope: CoroutineScope,
    /** Écoute précédente : le moteur est partagé, celle-ci attend qu'il soit rendu. */
    private var predecessor: DictationModel?,
    private val timing: DictationTiming,
    private val isTouchExploring: () -> Boolean,
    private val knownLabels: suspend () -> List<String>,
    private val analyze: suspend (text: String, knownLabels: List<String>) -> List<AnalyzedEntry>,
    private val reanalyze: (label: String) -> AnalyzedEntry,
    private val resolving: suspend (AnalyzedEntry) -> AnalyzedEntry,
) {
    enum class Phase {
        /** Moteur interrogé, micro demandé : écoute pas encore ouverte. */
        Starting,

        /** Modèle français en téléchargement. */
        Preparing,
        Listening,

        /** Dictée du système à l'écran, par-dessus l'app. */
        SystemDialog,
        Review,
        NothingHeard,

        /** Micro refusé une première fois : à quoi il sert, avant de redemander. */
        Explaining,
        Denied,

        /** Modèle à télécharger, sans réseau : la dictée du clavier reste. */
        Offline,
    }

    var phase by mutableStateOf(Phase.Starting)
        private set

    /** Le panneau se montre : pas avant de savoir si la dictée du système prend la place, ni pendant qu'elle l'a. */
    var isPresented by mutableStateOf(false)
        private set

    /** Texte arrêté et fin incertaine, pendant l'écoute. */
    var settled by mutableStateOf("")
        private set
    var volatile by mutableStateOf("")
        private set

    /** Niveau sonore, de 0 à 1. */
    var level by mutableFloatStateOf(0f)
        private set

    /** Phrase entendue, affichée au-dessus de la relecture. */
    var heard by mutableStateOf("")
        private set
    var entries by mutableStateOf<List<DictatedEntry>>(emptyList())
        private set

    /** Le panneau doit se fermer : annulé, dernier article retiré ou articles ajoutés. */
    var isClosed by mutableStateOf(false)
        private set

    /** « Dicter maintenant » pendant le téléchargement du modèle, ou s'il échoue. */
    val canUseSystemDialog: Boolean by lazy { engine.hasSystemDialog }

    private val requestChannel = Channel<DictationRequest>(Channel.UNLIMITED)

    /** Demandes à l'écran, chacune une seule fois, même après une rotation. */
    val requests: Flow<DictationRequest> = requestChannel.receiveAsFlow()

    private var microphoneAnswer = CompletableDeferred<MicrophoneAnswer>()
    private var explanationRead = CompletableDeferred<Unit>()
    private var systemText = CompletableDeferred<String?>()

    private var run: Job? = null

    /** « Terminé » touché avant que le micro soit ouvert : honoré dès que le moteur rend la main. */
    private var stopRequested = false
    private var isStreaming = false

    /** Le français dit installé ne l'est pas : aucune écoute possible sur l'appareil. */
    private var languageMissing = false

    /** L'écran est visible : le micro ne s'ouvre jamais derrière une autre app. */
    private val inForeground = MutableStateFlow(true)

    val isListening: Boolean get() = phase == Phase.Starting || phase == Phase.Listening

    /** Ouvre l'écoute (premier toucher du micro, « Réessayer »). */
    fun start() = launchRun(useSystemDialog = false)

    /** « Dicter maintenant » : la dictée du système, faute de modèle français. */
    fun startWithSystemDialog() = launchRun(useSystemDialog = true)

    private fun launchRun(useSystemDialog: Boolean) {
        if (isClosed) return
        val previous = run
        previous?.cancel()
        run =
            scope.launch {
                previous?.join()
                listen(useSystemDialog)
            }
    }

    /** Le moteur est rendu : écoute terminée ou abandonnée. */
    suspend fun released() {
        run?.join()
    }

    /** « Terminé », ou le micro touché à nouveau : la relecture suit. */
    fun finishListening() {
        if (!isListening) return
        stopRequested = true
        // Micro pas encore ouvert (autorisation, pause TalkBack, démarrage du moteur) : `listen` s'en charge.
        if (isStreaming) engine.stop()
    }

    /** « Annuler », glisser vers le bas, Retour : rien n'est ajouté, le micro est rendu. */
    fun cancel() {
        isClosed = true
        run?.cancel()
    }

    /** L'app passe derrière : l'écoute s'arrête, la relecture attend le retour ; un téléchargement continue. */
    fun enterBackground() {
        inForeground.value = false
        if (phase == Phase.Listening) finishListening()
    }

    fun enterForeground() {
        inForeground.value = true
    }

    fun answerMicrophone(answer: MicrophoneAnswer) {
        microphoneAnswer.complete(answer)
    }

    /** « Autoriser le micro », sous l'explication. */
    fun acceptExplanation() {
        explanationRead.complete(Unit)
    }

    /** Texte de la dictée du système ; `null` : fenêtre fermée sans rien dire. */
    fun answerSystemDialog(text: String?) {
        systemText.complete(text)
    }

    /** Retire un article de la relecture ; le dernier retiré ferme le panneau, sans rien ajouter. */
    fun remove(id: String) {
        entries = entries.filterNot { it.id == id }
        if (entries.isEmpty() && phase == Phase.Review) isClosed = true
    }

    /** Rayon montré dans le panneau « Article » pour le libellé en cours de saisie (#186). */
    suspend fun categoryOf(
        entry: AnalyzedEntry,
        label: String,
    ): String = categoryOfLabel(label, entry.label, entry.categoryId, reanalyze, resolving)

    /**
     * Panneau « Article » : libellé reclassé (le rayon peut changer), quantité telle que saisie, rayon choisi (#186).
     * Le même mot garde le rayon qu'il avait.
     */
    fun apply(
        edit: ItemEdit,
        id: String,
    ) {
        val old = entries.firstOrNull { it.id == id }?.entry ?: return
        val relabeled = edit.label?.let(reanalyze) ?: old
        val sameForm = relabeled.normalizedName == old.normalizedName
        val chosen = edit.chosenCategoryId ?: old.chosenCategoryId.takeIf { sameForm }
        val entry =
            relabeled.copy(
                quantity = if (edit.changesQuantity) edit.quantity else old.quantity,
                categoryId = chosen ?: if (sameForm) old.categoryId else relabeled.categoryId,
                chosenCategoryId = chosen,
            )
        replace(id, entry)
        if (sameForm || chosen != null) return
        // Autre mot : son rayon retenu ou celui du catalogue, lu en base, s'affiche dès qu'il est connu.
        scope.launch {
            val resolved = resolving(entry)
            if (entries.any { it.id == id && it.entry == entry }) replace(id, resolved)
        }
    }

    private fun replace(
        id: String,
        entry: AnalyzedEntry,
    ) {
        entries = entries.map { if (it.id == id) it.copy(entry = entry) else it }
    }

    /** « Ajouter N articles » : les articles relus, une seule fois, et le panneau se ferme. */
    fun confirm(): List<AnalyzedEntry> {
        if (phase != Phase.Review || isClosed) return emptyList()
        isClosed = true
        return entries.map { it.entry }
    }

    private suspend fun listen(useSystemDialog: Boolean) {
        reset()
        predecessor?.released()
        predecessor = null
        val labels = knownLabels()
        val preparation = if (useSystemDialog) SpeechPreparation.SystemDialog else engine.preparation()
        when (preparation) {
            SpeechPreparation.SystemDialog -> listenWithSystemDialog(labels)
            SpeechPreparation.Unavailable -> show(Phase.Offline)
            else -> listenOnDevice(preparation, labels)
        }
    }

    private fun reset() {
        phase = Phase.Starting
        settled = ""
        volatile = ""
        level = 0f
        heard = ""
        entries = emptyList()
        stopRequested = false
        languageMissing = false
        microphoneAnswer = CompletableDeferred()
        explanationRead = CompletableDeferred()
        systemText = CompletableDeferred()
    }

    private fun show(phase: Phase) {
        this.phase = phase
        isPresented = true
    }

    private suspend fun listenWithSystemDialog(labels: List<String>) {
        phase = Phase.SystemDialog
        isPresented = false
        requestChannel.send(DictationRequest.SystemDialog)
        val text = systemText.await()
        if (text == null) isClosed = true else review(text, labels)
    }

    private suspend fun listenOnDevice(
        preparation: SpeechPreparation,
        labels: List<String>,
    ) {
        isPresented = true
        if (!obtainMicrophone()) {
            phase = Phase.Denied
            return
        }
        when (if (preparation == SpeechPreparation.NeedsMicrophone) engine.preparation() else preparation) {
            SpeechPreparation.Ready -> {
                listenAndReview(labels)
            }

            SpeechPreparation.NeedsDownload -> {
                phase = Phase.Preparing
                if (install()) listenAndReview(labels) else phase = Phase.Offline
            }

            SpeechPreparation.SystemDialog -> {
                listenWithSystemDialog(labels)
            }

            SpeechPreparation.NeedsMicrophone, SpeechPreparation.Unavailable -> {
                phase = Phase.Offline
            }
        }
    }

    private suspend fun listenAndReview(labels: List<String>) {
        inForeground.first { it }
        phase = Phase.Listening
        if (isTouchExploring()) delay(timing.talkBackPause)
        // « Terminé » avant l'ouverture du micro : on ne l'ouvre pas.
        if (!stopRequested) hear(labels)
        if (languageMissing) phase = Phase.Offline else review(SpeechEvent.joined(settled, volatile), labels)
    }

    private suspend fun obtainMicrophone(): Boolean {
        if (engine.isMicrophoneGranted) return true
        requestChannel.send(DictationRequest.Microphone(explained = false))
        var answer = microphoneAnswer.await()
        if (answer == MicrophoneAnswer.NeedsExplanation) {
            phase = Phase.Explaining
            explanationRead.await()
            phase = Phase.Starting
            microphoneAnswer = CompletableDeferred()
            requestChannel.send(DictationRequest.Microphone(explained = true))
            answer = microphoneAnswer.await()
        }
        return answer == MicrophoneAnswer.Granted
    }

    @Suppress("TooGenericExceptionCaught") // Toute panne du téléchargement mène au clavier.
    private suspend fun install(): Boolean =
        try {
            engine.install()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
            false
        }

    /** Micro ouvert jusqu'au silence, à la durée maximale ou à « Terminé ». Il est rendu dans tous les cas. */
    @Suppress("TooGenericExceptionCaught") // Écoute interrompue : ce qui a été entendu passe en relecture.
    private suspend fun hear(labels: List<String>) {
        try {
            val events = engine.start(labels)
            isStreaming = true
            if (stopRequested) engine.stop()
            coroutineScope {
                val limit = launch { stopAfter(timing.maximum) }
                var quiet = launch { stopAfter(timing.initialSilence) }
                events.collect { event ->
                    when (event) {
                        is SpeechEvent.Level -> {
                            level = event.level
                        }

                        is SpeechEvent.Transcript -> {
                            val changed = event.settled != settled || event.volatile != volatile
                            settled = event.settled
                            volatile = event.volatile
                            if (changed) {
                                quiet.cancel()
                                quiet = launch { stopAfter(timing.silence) }
                            }
                        }
                    }
                }
                limit.cancel()
                quiet.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: LanguageUnavailableException) {
            languageMissing = settled.isEmpty() && volatile.isEmpty()
        } catch (ignored: Exception) {
            // Appel, autre app, service en panne.
        } finally {
            isStreaming = false
            engine.release()
        }
    }

    private suspend fun stopAfter(duration: Duration) {
        delay(duration)
        engine.stop()
    }

    private suspend fun review(
        text: String,
        labels: List<String>,
    ) {
        level = 0f
        heard = text
        entries = analyze(text, labels).map { DictatedEntry(Uuid.random().toString(), it) }
        show(if (entries.isEmpty()) Phase.NothingHeard else Phase.Review)
    }
}
