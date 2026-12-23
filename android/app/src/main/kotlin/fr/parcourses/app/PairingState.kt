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

/** Calendrier proposé au partage ; [canWrite] : propriétaire ou éditeur. */
internal data class PairingCalendar(
    val id: String,
    val name: String,
    val canWrite: Boolean,
)

/** Mêmes étapes et mêmes textes que `PairingModel` sur iOS. */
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

    /** Calendrier → écriture permise. Absent : non partagé. */
    val rights = mutableStateMapOf<String, Boolean>()
    private var attemptId: String? = null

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
            val seconds = (data["expires_in"] as? JsonPrimitive)?.longOrNull ?: MAX_SECONDS
            deadline = System.nanoTime() + seconds * NANOS_PER_SECOND
            calendars =
                (remote.menusRequest("calendars_list", buildJsonObject {})["calendars"] as? JsonArray)
                    .orEmpty()
                    .map { it.jsonObject }
                    .map { PairingCalendar(it.text("id"), it.text("name"), it.text("role") in WRITERS) }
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

    suspend fun decide(approve: Boolean) {
        val attempt = attemptId ?: return
        if (busy || phase != PairingPhase.Ready) return
        busy = true
        message = null
        try {
            val data =
                call(
                    buildJsonObject {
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
                    },
                )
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
                message = text(e.code)
            } else {
                fail("La connexion n’a pas abouti. Relancez-la depuis votre agent.")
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
                        (if (clientName == UNNAMED) "votre agent" else clientName) +
                        " que Parcourses est connecté ; sinon, recommencez."
                }
            }

    /** Dialogue fermé sans décision : la demande redevient disponible. */
    suspend fun release() {
        val attempt = attemptId ?: return
        if (phase != PairingPhase.Ready || busy) return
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
        private val WRITERS = setOf("owner", "editor")
        private val RETRYABLE = setOf("calendar_access_denied", "in_progress", "rate_limited")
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

/** Ce que le dialogue demande à l'app : connexion, changement de compte, abandon. */
internal data class PairingActions(
    val signIn: () -> Unit,
    val switchAccount: () -> Unit,
    val close: () -> Unit,
)
