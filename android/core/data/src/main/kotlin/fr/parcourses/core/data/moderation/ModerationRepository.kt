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

    /**
     * [blockedUser] : compte bloqué avec [block] quand l'écran le connaît (propriétaire d'une liste) ; un membre est
     * sa cible, l'expéditeur d'une invitation est demandé au serveur. [leaving] : liste de l'écran ouvert quittée du
     * fait du blocage, retirée de l'appareil.
     */
    suspend fun reportContent(
        kind: ContentReportKind,
        targetId: String,
        block: Boolean = false,
        blockedUser: String? = null,
        leaving: String? = null,
    ): ContentReportResult

    suspend fun blockUser(
        userId: String,
        leaving: String? = null,
    )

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
    /**
     * Retire de l'appareil une liste quittée par le blocage de son propriétaire, avant la descente (comme iOS) : la
     * liste part même hors ligne juste après, et la descente ne l'annonce pas comme « n'est plus partagée ».
     */
    private val forgetList: suspend (String) -> Unit = {},
    /** Listes partagées avec moi dont ce compte est propriétaire : je les quitte en le bloquant (§6.3). */
    private val listsOwnedBy: suspend (String) -> List<String> = { emptyList() },
) : ModerationService {
    override val reportedProductIds: StateFlow<Set<String>> get() = reportedProducts.reportedProductIds

    override suspend fun reportContent(
        kind: ContentReportKind,
        targetId: String,
        block: Boolean,
        blockedUser: String?,
        leaving: String?,
    ): ContentReportResult {
        val blocked = if (block) blockedUser ?: blockedBy(kind, targetId) else null
        val result =
            try {
                call { it.reportContent(kind, Uuid.parse(targetId), block) }
            } catch (e: ModerationFailure) {
                if (e.kind == ContentReportErrorKind.NotFound) gone(kind, targetId)
                throw e
            }
        // Le produit disparaît des suggestions de cet appareil.
        if (kind == ContentReportKind.Product) reportedProducts.add(targetId)
        if (block) synced(blocked, leaving)
        return result
    }

    /**
     * Compte bloqué par « Signaler et bloquer » : le membre signalé, ou l'expéditeur de l'invitation, demandé avant
     * l'appel (l'invitation disparaît avec le blocage). Sans réponse, le signalement part quand même : seules les
     * listes de cette personne ne seraient pas oubliées avant la descente.
     */
    private suspend fun blockedBy(
        kind: ContentReportKind,
        targetId: String,
    ): String? =
        when (kind) {
            ContentReportKind.Member -> targetId
            ContentReportKind.Invitation -> runCatching { invitationSender(targetId) }.getOrElse(::nullUnlessCancelled)
            else -> null
        }

    /**
     * Cible disparue (`not_found`) : un produit déjà retiré du catalogue (quarantaine, §12) est masqué ici aussi,
     * sinon l'échec se répète ; un membre parti ou une liste quittée : la descente remet l'appareil à jour.
     */
    private suspend fun gone(
        kind: ContentReportKind,
        targetId: String,
    ) {
        when (kind) {
            ContentReportKind.Product -> reportedProducts.add(targetId)
            ContentReportKind.Member, ContentReportKind.List -> quietly { pull() }
            else -> Unit
        }
    }

    override suspend fun blockUser(
        userId: String,
        leaving: String?,
    ) {
        try {
            call { it.blockUser(Uuid.parse(userId)) }
        } catch (e: ModerationFailure) {
            if (e.kind == ContentReportErrorKind.NotFound) quietly { pull() }
            throw e
        }
        synced(userId, leaving)
    }

    override suspend fun invitationSender(invitationId: String): String =
        call { it.invitationSender(Uuid.parse(invitationId)) }.toString()

    /**
     * Après un blocage, les listes dont [blocked] est propriétaire sont oubliées avant la descente, qui sinon
     * annoncerait chacune comme un retrait (« n'est plus partagée avec vous ») alors que c'est moi qui pars (§6.3) ;
     * [leaving] aussi, quand l'appareil ne connaît pas son propriétaire. Une panne ne fait pas échouer le blocage,
     * déjà fait : la prochaine synchronisation rattrapera.
     */
    private suspend fun synced(
        blocked: String?,
        leaving: String?,
    ) {
        val left = mutableSetOf<String>()
        if (blocked != null) quietly { left += listsOwnedBy(blocked) }
        if (leaving != null) left += leaving
        left.forEach { quietly { forgetList(it) } }
        quietly { pull() }
    }

    private fun <T> nullUnlessCancelled(error: Throwable): T? =
        if (error is CancellationException) throw error else null

    private suspend fun quietly(step: suspend () -> Unit) {
        runCatching { step() }.onFailure { if (it is CancellationException) throw it }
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
