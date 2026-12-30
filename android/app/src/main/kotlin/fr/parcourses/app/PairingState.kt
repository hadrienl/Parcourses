package fr.parcourses.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Demande à approuver (#158, lot 2) : secret du lien (absent quand le code est saisi) et code court. */
data class PairingSecret(
    val claimSecret: String?,
    val code: String,
) {
    val displayCode: String get() = "${code.take(4)}-${code.drop(4)}"
}

internal enum class PairingPhase { Loading, NeedsAccount, Ready, Approved, Denied, Failed }

/**
 * Remise du retour à l'agent, une fois l'accord donné (#335) : « connecté » ne se dit qu'à [Delivered].
 * [Unconfirmed] : échéance passée sans cette réponse. Ce n'est pas un échec : l'accusé de réception peut se perdre.
 */
internal enum class PairingDelivery { Waiting, Delivered, Unconfirmed }

/**
 * Calendrier proposé au partage ; [canWrite] : propriétaire ou éditeur.
 * [isOwner] : seul un calendrier à soi a pu être créé ici.
 */
internal data class PairingCalendar(
    val id: String,
    val name: String,
    val canWrite: Boolean,
    val isOwner: Boolean,
)

/**
 * Lecture des calendriers (#396). [Stale] : création interrompue, la liste est à relire avant tout nouvel essai.
 * [Failed] : illisible, ce n'est pas « aucun calendrier ».
 */
internal enum class CalendarsReading { Done, Stale, Failed }

/** Mêmes étapes et mêmes textes que `PairingModel` sur iOS. */
@Suppress("TooManyFunctions")
internal class PairingState(
    val secret: PairingSecret,
    private val gateway: RemoteGateway?,
) {
    var phase by mutableStateOf(PairingPhase.Loading)
        private set
    var delivery by mutableStateOf(PairingDelivery.Waiting)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** Pourquoi le compte n'a pas changé, sous « Changer de compte » (#340). */
    var switchMessage by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf("")
        private set
    var clientName by mutableStateOf("")
        private set
    var redirectHost by mutableStateOf("")
        private set
    var scope by mutableStateOf("")
        private set
    var alreadyConsented by mutableStateOf(false)
        private set
    var calendars by mutableStateOf(emptyList<PairingCalendar>())
        private set
    var confirmed by mutableStateOf(false)

    /** Premier calendrier, à nommer ici s'il n'y en a aucun (#396). */
    val first = FirstCalendar()
    var reading by mutableStateOf(CalendarsReading.Done)
        private set
    var creating by mutableStateOf(false)
        private set

    /** Calendriers en cours de relecture : fermer rend quand même la demande. */
    private var rereading = false

    /** Dialogue fermé pendant la création : rien ne doit plus être approuvé. */
    private var closed = false

    /** Aucun calendrier, le serveur l'a dit : le nom du premier est demandé. */
    val needsCalendar get() = reading == CalendarsReading.Done && calendars.isEmpty()

    val canApprove
        get() = !busy && confirmed && if (needsCalendar) first.problem == null else rights.isNotEmpty()

    /** Calendrier → écriture permise. Absent : non partagé. */
    val rights = mutableStateMapOf<String, Boolean>()
    private var attemptId: String? = null

    /** Décision partie sans réponse claire (#340) ; vrai si un accord a pu être enregistré, `null` sans doute. */
    private var unanswered: Boolean? = null

    /**
     * L'accord envoyé donne l'écriture sur un calendrier au moins (#385). `null` : sans accord, ou deux envois
     * différents dont on ne sait pas lequel le serveur a gardé.
     */
    var grantsWriting by mutableStateOf<Boolean?>(null)
        private set

    /** Échéance de la demande (`System.nanoTime`), 285 s au plus (serveur). */
    private var deadline = 0L

    /** Lectures relancées par [retry] : le dialogue relit la demande à chaque nouvelle valeur. */
    var retries by mutableIntStateOf(0)
        private set

    /** Lien rouvert : une demande en échec ou sans compte est relue ; en cours ou décidée, elle reste telle quelle. */
    fun retry() {
        if (phase != PairingPhase.Failed && phase != PairingPhase.NeedsAccount) return
        phase = PairingPhase.Loading
        retries++
    }

    suspend fun claim() {
        phase = PairingPhase.Loading
        message = null
        try {
            val remote = gateway ?: throw Refusal("")
            val data =
                call(
                    buildJsonObject {
                        put("action", "claim")
                        val link = secret.claimSecret
                        if (link != null) put("claim_secret", link) else put("code", secret.code)
                    },
                )
            attemptId = data.text("attempt_id")
            unanswered = null
            val seconds = (data["expires_in"] as? JsonPrimitive)?.longOrNull ?: MAX_SECONDS
            deadline = System.nanoTime() + seconds * NANOS_PER_SECOND
            calendars = remote.pairingCalendars()
            reading = CalendarsReading.Done
            clientName = data.text("client_name").ifBlank { UNNAMED }
            redirectHost = data.text("redirect_host")
            scope = data.text("scope")
            alreadyConsented = data.flag("already_consented")
            val grants =
                (data["grants"] as? JsonArray)
                    .orEmpty()
                    .map { it.jsonObject }
                    .associate { it.text("calendar_id") to it.flag("writable") }
                    // Rôle réduit à la lecture depuis : l'ancien droit d'écriture ne se propose plus.
                    .mapValues { (id, writable) -> writable && calendars.any { it.id == id && it.canWrite } }
            rights.clear()
            rights.putAll(initialRights(grants, calendars.map { it.id }))
            phase = PairingPhase.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            if (e.code == "account_required") phase = PairingPhase.NeedsAccount else fail(text(e.code))
        } catch (_: RemoteError.Unauthorized) {
            // Aucune session sur cet appareil : même issue qu'un compte sans e-mail.
            phase = PairingPhase.NeedsAccount
        } catch (_: Exception) {
            fail(text(""))
        }
    }

    /**
     * « Autoriser » : crée d'abord le premier calendrier s'il n'y en a aucun (#396), puis approuve. Créé, il reste
     * coché : un nouvel essai après un échec n'envoie plus que l'accord. [create] rend son identifiant, ou `null`.
     */
    suspend fun approve(create: suspend (String) -> String?) {
        if (busy || phase != PairingPhase.Ready) return
        if (needsCalendar && (first.problem != null || !createFirst(create))) return
        decide(approve = true)
    }

    /** Vrai si le calendrier est créé et coché, et que l'accord peut partir. */
    private suspend fun createFirst(create: suspend (String) -> String?): Boolean {
        val name = first.cleanName
        busy = true
        creating = true
        closed = false
        message = null
        switchMessage = null
        // Avant l'envoi : une rotation l'interrompt sans que la réponse soit lue.
        reading = CalendarsReading.Stale
        first.sent = name
        try {
            val id = create(name)
            if (id != null) {
                calendars = listOf(PairingCalendar(id, name, canWrite = true, isOwner = true))
                reading = CalendarsReading.Done
            } else {
                // Réponse perdue : le calendrier existe peut-être. La liste relue tranche, sinon un autre nom ferait un
                // doublon.
                fetchCalendars()
            }
            val found = calendars.singleOrNull()?.takeIf { it.isOwner && it.name == name }
            if (found != null) {
                rights[found.id] = first.writable
                first.sent = null
            } else {
                message =
                    when {
                        reading != CalendarsReading.Done -> FirstCalendar.UNSURE
                        calendars.isEmpty() -> FirstCalendar.FAILURE
                        else -> FirstCalendar.CHANGED
                    }
            }
            return found != null && !closed
        } finally {
            creating = false
            busy = false
        }
    }

    /** Relit les calendriers après une lecture en échec ou une création interrompue. */
    suspend fun readCalendars() {
        if (busy || phase != PairingPhase.Ready) return
        busy = true
        rereading = true
        message = null
        try {
            fetchCalendars()
        } finally {
            rereading = false
            busy = false
        }
    }

    /** Un calendrier unique est proposé en lecture seule, comme à l'ouverture, sauf celui créé ici avec l'écriture. */
    private suspend fun fetchCalendars() {
        try {
            calendars = (gateway ?: throw Refusal("")).pairingCalendars()
            reading = CalendarsReading.Done
            val only = calendars.singleOrNull()
            if (rights.isEmpty() && only != null) rights[only.id] = first.writes(only.name, only.isOwner)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            reading = CalendarsReading.Failed
        }
    }

    suspend fun decide(approve: Boolean) {
        val attempt = attemptId ?: return
        if (busy || phase != PairingPhase.Ready) return
        busy = true
        message = null
        switchMessage = null
        // Avant l'envoi : une rotation l'interrompt sans que la réponse soit lue.
        val before = unanswered
        unanswered = approve || before == true
        if (approve) grantsWriting = rights.writing(previous = grantsWriting, doubt = before == true)
        try {
            val data = call(decisionBody(attempt, approve, rights))
            // La décision rendue par le serveur, pas celle demandée : après une réponse perdue, la première l'emporte.
            when (data.text("state")) {
                "approved" -> phase = PairingPhase.Approved
                "denied" -> phase = PairingPhase.Denied
                else -> message = text("")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            if (e.code in RETRYABLE) {
                // Décision jamais prise en compte : seul un envoi précédent peut encore laisser un doute.
                if (e.code != "in_progress") unanswered = before
                message = text(e.code)
            } else {
                fail(NOT_COMPLETED)
            }
        } catch (_: Exception) {
            // Réponse perdue : la même décision peut être renvoyée, le serveur ne la rejoue pas auprès d'Auth.
            message = text("")
        } finally {
            busy = false
        }
    }

    /** Suit la remise du retour après un accord, jusqu'à l'échéance de la demande. */
    suspend fun followDelivery(intervalMs: Long = DELIVERY_POLL_MS) {
        val attempt = attemptId ?: return
        while (phase == PairingPhase.Approved && delivery == PairingDelivery.Waiting) {
            val answer = deliveryAnswer(attempt)
            when {
                answer == "delivered" -> {
                    delivery = PairingDelivery.Delivered
                }

                // Serveur d'avant cette lecture : l'accord est enregistré, l'app n'en sait pas plus.
                answer == "invalid_request" -> {
                    return
                }

                answer in LOST || System.nanoTime() >= deadline -> {
                    delivery = PairingDelivery.Unconfirmed
                }

                else -> {
                    delay(intervalMs)
                }
            }
        }
    }

    /** État ou refus rendu par le serveur ; `null` sans réponse : nouvel essai, sans rien affirmer. */
    private suspend fun deliveryAnswer(attempt: String): String? =
        try {
            call(
                buildJsonObject {
                    put("action", "status")
                    put("attempt_id", attempt)
                },
            ).text("state")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            e.code
        } catch (_: Exception) {
            null
        }

    /** Texte d'une connexion approuvée, selon la remise du retour. Mêmes textes que sur iOS. */
    val approvedText: String
        get() =
            when (delivery) {
                PairingDelivery.Waiting -> {
                    "Accord enregistré. Revenez à l’agent sur l’écran qui a lancé la connexion : il la termine."
                }

                PairingDelivery.Delivered -> {
                    "$clientName est connecté."
                }

                PairingDelivery.Unconfirmed -> {
                    "Accord enregistré, mais Parcourses n’a pas pu confirmer la connexion. Vérifiez dans " +
                        "$agentName que Parcourses est connecté ; sinon, recommencez."
                }
            }

    /**
     * « Changer de compte » (#340) : rend la demande, boutons désactivés, et dit si le compte peut changer. Une
     * décision partie sans réponse est d'abord relue : enregistrée, elle s'affiche et le compte reste.
     */
    suspend fun leaveAccount(): Boolean {
        val attempt = attemptId?.takeIf { !busy && phase == PairingPhase.Ready } ?: return false
        busy = true
        switchMessage = null
        var leaves = false
        try {
            leaves = unanswered == null || isStillUndecided(attempt)
            if (leaves) sendRelease(attempt)
        } catch (e: CancellationException) {
            leaves = false
            throw e
        } finally {
            // Le compte change : les boutons restent désactivés jusqu'à la disparition du dialogue.
            busy = leaves
        }
        return leaves
    }

    /** Relit la décision enregistrée par le serveur ; vrai s'il n'en a aucune. Sinon, montre ce qu'il en est. */
    private suspend fun isStillUndecided(attempt: String): Boolean {
        when (deliveryAnswer(attempt)) {
            "claimed" -> {
                // Doute levé : interrompu avant de partir, un second appui n'a plus rien à relire.
                unanswered = null
                return true
            }

            "approved", "delivered" -> {
                phase = PairingPhase.Approved
            }

            "denied" -> {
                phase = PairingPhase.Denied
            }

            "deciding" -> {
                switchMessage = text("in_progress")
            }

            "failed" -> {
                fail(NOT_COMPLETED)
            }

            // Annulée depuis la page de l'agent : seulement possible avant toute décision.
            "cancelled" -> {
                fail(GONE)
            }

            "not_found" -> {
                fail(if (unanswered == true) approvalMayBeRecorded else GONE)
            }

            else -> {
                switchMessage = UNKNOWN_DECISION
            }
        }
        return false
    }

    private val approvalMayBeRecorded: String
        get() =
            "Cette demande n’est plus valable, mais votre accord a peut-être été enregistré avec ce compte. " +
                "Vérifiez dans $agentName que Parcourses est connecté ; sinon, recommencez."

    /** Nom du client dans une phrase. */
    private val agentName get() = if (clientName == UNNAMED) "votre agent" else clientName

    /** Dialogue fermé sans décision : la demande redevient disponible, même pendant la création d'un calendrier. */
    suspend fun release() {
        val attempt = attemptId ?: return
        val deciding = busy && !creating && !rereading
        if (phase != PairingPhase.Ready || deciding) return
        closed = true
        sendRelease(attempt)
    }

    private suspend fun sendRelease(attempt: String) {
        try {
            call(
                buildJsonObject {
                    put("action", "release")
                    put("attempt_id", attempt)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // La demande expire seule.
        }
    }

    private fun fail(text: String) {
        failure = text
        phase = PairingPhase.Failed
    }

    private class Refusal(
        val code: String,
    ) : Exception()

    private suspend fun call(body: JsonObject): JsonObject {
        val data = (gateway ?: throw Refusal("")).pairingRequest(body)
        (data["error"] as? JsonPrimitive)?.contentOrNull?.let { throw Refusal(it) }
        return data
    }

    companion object {
        private const val UNNAMED = "Cet agent"
        private const val MAX_SECONDS = 285L
        private const val NANOS_PER_SECOND = 1_000_000_000L
        private const val DELIVERY_POLL_MS = 2_000L
        private val LOST = setOf("not_found", "account_required")
        private val RETRYABLE = setOf("calendar_access_denied", "in_progress", "rate_limited")
        private const val NOT_COMPLETED = "La connexion n’a pas abouti. Relancez-la depuis votre agent."
        private const val UNKNOWN_DECISION =
            "Votre réponse a peut-être déjà été enregistrée avec ce compte. Vérifiez la connexion, puis réessayez."
        const val GONE = "Cette demande n’est plus valable. Relancez la connexion depuis votre agent."

        /** Droits déjà accordés à ce client, sinon le calendrier unique en lecture seule. */
        fun initialRights(
            grants: Map<String, Boolean>,
            calendars: List<String>,
        ): Map<String, Boolean> {
            val existing = grants.filterKeys { it in calendars }
            return when {
                existing.isNotEmpty() -> existing
                calendars.size == 1 -> mapOf(calendars.single() to false)
                else -> emptyMap()
            }
        }

        fun text(code: String): String =
            when (code) {
                "not_found", "conflict" -> GONE
                "rate_limited" -> "Trop de tentatives. Patientez quelques minutes, puis réessayez."
                "calendar_access_denied" -> "Vous n’avez plus le droit de partager l’un de ces calendriers."
                "in_progress" -> "La décision est en cours. Patientez un instant, puis réessayez."
                else -> "Le service Parcourses est indisponible. Vérifiez la connexion, puis réessayez."
            }
    }
}

private val WRITERS = setOf("owner", "editor")

private suspend fun RemoteGateway.pairingCalendars(): List<PairingCalendar> =
    (menusRequest("calendars_list", buildJsonObject {})["calendars"] as? JsonArray)
        .orEmpty()
        .map { it.jsonObject }
        .map {
            val role = it.text("role")
            PairingCalendar(it.text("id"), it.text("name"), canWrite = role in WRITERS, isOwner = role == "owner")
        }

/**
 * Écriture donnée par l'accord qui part. [doubt] : un accord précédent, resté sans réponse, a pu l'emporter ;
 * `null` s'il portait d'autres droits.
 */
private fun Map<String, Boolean>.writing(
    previous: Boolean?,
    doubt: Boolean,
): Boolean? = values.any { it }.takeIf { !doubt || previous == it }

/** Demande `decide` ; [rights] : calendriers partagés par un accord. */
private fun decisionBody(
    attempt: String,
    approve: Boolean,
    rights: Map<String, Boolean>,
) = buildJsonObject {
    put("action", "decide")
    put("attempt_id", attempt)
    put("decision", if (approve) "approve" else "deny")
    if (approve) {
        putJsonArray("calendars") {
            rights.forEach { (id, writable) ->
                addJsonObject {
                    put("id", id)
                    put("writable", writable)
                }
            }
        }
    }
}

/** Ce que le dialogue demande à l'app : connexion, changement de compte, abandon. */
internal data class PairingActions(
    val signIn: () -> Unit,
    val switchAccount: () -> Unit,
    val close: () -> Unit,
    /** « Voir mes menus », une fois l'agent connecté (#385). */
    val showMenus: () -> Unit = {},
    /** Crée le premier calendrier (#396) et rend son identifiant ; `null` sans réponse claire. */
    val createCalendar: suspend (String) -> String? = { null },
    /** Attend la création lancée par une demande fermée depuis : la liste serait lue trop tôt. */
    val settled: suspend () -> Unit = {},
)
