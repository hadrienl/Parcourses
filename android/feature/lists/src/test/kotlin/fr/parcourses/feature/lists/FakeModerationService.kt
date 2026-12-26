package fr.parcourses.feature.lists

import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.InMemoryReportedProducts
import fr.parcourses.core.data.moderation.ModerationFailure
import fr.parcourses.core.data.moderation.ModerationService
import fr.parcourses.core.network.dto.ContentReportKind
import fr.parcourses.core.network.dto.ContentReportResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlin.uuid.Uuid

/** Doublure de la modération (#173) : appels enregistrés, échec programmable, produits signalés en mémoire. */
class FakeModerationService : ModerationService {
    private val products = InMemoryReportedProducts()

    override val reportedProductIds: StateFlow<Set<String>> get() = products.reportedProductIds

    /** Tenu fermé, le signalement attend la réponse du serveur. */
    var gate: CompletableDeferred<Unit>? = null

    /** Compte bloqué passé par l'écran à chaque « Signaler et bloquer ». */
    val blockedUsers = mutableListOf<String?>()

    /** Prochain échec, consommé par l'appel suivant. */
    var failure: ContentReportErrorKind? = null
    val calls = mutableListOf<String>()

    private fun enter(call: String) {
        calls += call
        failure?.let {
            failure = null
            throw ModerationFailure(it)
        }
    }

    override suspend fun reportContent(
        kind: ContentReportKind,
        targetId: String,
        block: Boolean,
        blockedUser: String?,
        leaving: String?,
    ): ContentReportResult {
        gate?.await()
        if (block) blockedUsers += blockedUser
        enter("report:${kind.wireName}:$targetId:$block")
        leaving?.let { left += it }
        if (kind == ContentReportKind.Product) products.add(targetId)
        return ContentReportResult(Uuid.random(), notified = true)
    }

    override suspend fun blockUser(
        userId: String,
        leaving: String?,
    ) {
        enter("block:$userId")
        leaving?.let { left += it }
    }

    /** Listes retirées de l'appareil après le blocage de leur propriétaire. */
    val left = mutableListOf<String>()

    /** Expéditeur renvoyé par `invitation_sender`. */
    var invitationSender = "00000000-0000-4000-8000-0000000005e7"

    override suspend fun invitationSender(invitationId: String): String =
        invitationSender.also { enter("sender:$invitationId") }
}
