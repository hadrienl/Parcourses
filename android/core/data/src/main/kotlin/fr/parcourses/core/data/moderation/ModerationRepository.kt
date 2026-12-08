package fr.parcourses.core.data.moderation

import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.SharingRequestError
import fr.parcourses.core.network.dto.ContentReportKind
import fr.parcourses.core.network.dto.ContentReportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlin.uuid.Uuid

/** Échec d'un signalement ou d'un blocage, déjà traduit en message (#173 §7). */
class ModerationFailure(
    val kind: ContentReportErrorKind,
    cause: Throwable? = null,
) : Exception(kind.wireName, cause)

/**
 * Signaler et bloquer (#173), vus par les écrans ; une doublure les remplace dans les tests. Réseau exigé, rien en
 * file : un échec lève [ModerationFailure]. Mêmes noms qu'iOS (`reportContent`, `blockUser`,
 * `invitationSender`).
 */
interface ModerationService {
    /** Produits signalés depuis cet appareil, masqués des suggestions. */
    val reportedProductIds: StateFlow<Set<String>>

    suspend fun reportContent(
        kind: ContentReportKind,
        targetId: String,
        block: Boolean = false,
    ): ContentReportResult

    suspend fun blockUser(userId: String)

    /** Expéditeur d'une invitation reçue, pour « Bloquer {prénom} » (même nom qu'iOS). */
    suspend fun invitationSender(invitationId: String): String
}

class ModerationRepository(
    private val gateway: RemoteGateway?,
    private val reportedProducts: ReportedProducts,
    private val isOnline: () -> Boolean = { true },
    /**
     * Descente complète, attendue après un blocage : le serveur a retiré des listes (celles du compte bloqué) ; elles
     * quittent l'appareil avant que l'écran ne se mette à jour.
     */
    private val pull: suspend () -> Unit = {},
) : ModerationService {
    override val reportedProductIds: StateFlow<Set<String>> get() = reportedProducts.reportedProductIds

    override suspend fun reportContent(
        kind: ContentReportKind,
        targetId: String,
        block: Boolean,
    ): ContentReportResult {
        val result = call { it.reportContent(kind, Uuid.parse(targetId), block) }
        // Le produit disparaît des suggestions de cet appareil, même si l'e-mail à l'équipe n'est pas parti.
        if (kind == ContentReportKind.Product) reportedProducts.add(targetId)
        if (block) synced()
        return result
    }

    override suspend fun blockUser(userId: String) {
        call { it.blockUser(Uuid.parse(userId)) }
        synced()
    }

    override suspend fun invitationSender(invitationId: String): String =
        call { it.invitationSender(Uuid.parse(invitationId)) }.toString()

    /** Une panne de la descente ne fait pas échouer le blocage, déjà fait : la prochaine synchronisation rattrapera. */
    private suspend fun synced() {
        runCatching { pull() }.onFailure { if (it is CancellationException) throw it }
    }

    @Suppress("TooGenericExceptionCaught") // toute panne devient un message ; l'annulation est relancée
    private suspend fun <T> call(operation: suspend (RemoteGateway) -> T): T {
        val remote = gateway?.takeIf { isOnline() } ?: throw ModerationFailure(ContentReportErrorKind.Offline)
        return try {
            operation(remote)
        } catch (e: Exception) {
            throw e as? CancellationException ?: ModerationFailure(ModerationDecisions.reportErrorKind(errorOf(e)), e)
        }
    }

    private companion object {
        /** Entrée de [ModerationDecisions.reportErrorKind] : message du serveur, `null` sans réponse. */
        fun errorOf(error: Exception): String? =
            when (error) {
                is SharingRequestError -> error.error
                is RemoteError.Network -> null
                is RemoteError.Unauthorized -> "unauthorized"
                is RemoteError.Forbidden -> "not allowed"
                else -> "rpc_failed"
            }
    }
}
