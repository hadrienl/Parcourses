package fr.parcourses.core.network

import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.CategoryRow
import fr.parcourses.core.network.dto.CheckUpload
import fr.parcourses.core.network.dto.ContentReportKind
import fr.parcourses.core.network.dto.ContentReportResult
import fr.parcourses.core.network.dto.EmailCodePurpose
import fr.parcourses.core.network.dto.GraphSnapshotResponse
import fr.parcourses.core.network.dto.InvitationAcceptance
import fr.parcourses.core.network.dto.InvitationPreview
import fr.parcourses.core.network.dto.ListItemFields
import fr.parcourses.core.network.dto.ListItemRow
import fr.parcourses.core.network.dto.ListItemUpsert
import fr.parcourses.core.network.dto.ListMemberRow
import fr.parcourses.core.network.dto.ListRow
import fr.parcourses.core.network.dto.ListSharing
import fr.parcourses.core.network.dto.ListUpsert
import fr.parcourses.core.network.dto.NearbyStoreRow
import fr.parcourses.core.network.dto.ProductResolutionRequest
import fr.parcourses.core.network.dto.ProfileRow
import fr.parcourses.core.network.dto.ReceivedInvitation
import fr.parcourses.core.network.dto.RemoteProduct
import fr.parcourses.core.network.dto.RemoteUnpublishedProduct
import fr.parcourses.core.network.dto.ResolvedProductRow
import fr.parcourses.core.network.dto.SentInvitation
import fr.parcourses.core.network.dto.StoreSearchRow
import fr.parcourses.core.network.dto.TombstoneRow
import fr.parcourses.core.network.dto.VerifiedCode
import fr.parcourses.core.network.dto.VisitAccess
import fr.parcourses.core.network.dto.VisitInsert
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Accès distant de l'app. [SupabaseGateway] en est l'implémentation ; les tests fournissent une doublure.
 * Toutes les écritures sont idempotentes : la file peut les rejouer. Elles lèvent [RemoteError].
 * Même contrat que `RemoteGateway` côté iOS.
 */
@Suppress("TooManyFunctions")
interface RemoteGateway {
    val menusEndpoint: String? get() = null

    /** API des menus partagée avec le serveur MCP. */
    suspend fun menusRequest(
        action: String,
        arguments: kotlinx.serialization.json.JsonObject,
    ): kotlinx.serialization.json.JsonObject = throw RemoteError.Unauthorized()

    /**
     * Photo privée d'une recette (#182), lue dans le bucket `menu-images` avec le jeton de [account].
     * [RemoteError.Forbidden] si elle n'est pas lisible par ce compte ; [RemoteError.AccountChanged] si la session est
     * celle d'un autre.
     */
    suspend fun menuImageData(
        path: String,
        account: Uuid,
    ): ByteArray = throw RemoteError.Unauthorized()

    /** Jumelage d'une connexion d'agent (#158, lot 2) : corps et réponse de la fonction `oauth-pairing`. */
    suspend fun pairingRequest(body: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject =
        throw RemoteError.Unauthorized()

    /** Renvoie l'utilisateur courant, et crée un compte anonyme s'il n'y a pas de session. */
    suspend fun ensureSession(captchaToken: String? = null): Uuid

    /** Compte de la session existante, sans jamais en créer : [RemoteError.Unauthorized] s'il n'y en a pas. */
    suspend fun currentAccountId(): Uuid

    /**
     * Interroge le serveur : [RemoteError.Unauthorized] si la session n'y est plus valable. [refresh] : rafraîchit
     * d'abord la session, et vise le compte de la session même s'il diffère du dernier connu (vérification d'une
     * suppression du compte, #68 : `refresh_token_not_found` ou `user_not_found` prouvent qu'il n'existe plus).
     */
    suspend fun verifySession(refresh: Boolean = false)

    /**
     * Compte de la session, même différent du dernier connu. Jamais de création : [RemoteError.Unauthorized]
     * sans session, [RemoteError.SecureStorageLocked] si le stockage chiffré est inaccessible.
     */
    suspend fun sessionAccountId(): Uuid

    /**
     * Compte de la session enregistrée, lu **dans le stockage chiffré**, sans importer la session dans le SDK (qui la
     * rafraîchirait en arrière-plan et la laisserait nulle en mémoire), ni réseau ; `null` sans session.
     * [RemoteError.SecureStorageLocked] si le stockage chiffré est illisible.
     */
    suspend fun storedSessionAccount(): StoredSessionAccount?

    /** Les données locales ont été réidentifiées pour [id] : il devient le dernier compte connu. */
    suspend fun acknowledgeAccount(id: Uuid)

    /**
     * Supprime, sur le serveur, le compte de la session et tout ce qui y est rattaché (RPC `delete_my_account`, #68).
     * Rafraîchit d'abord la session : le jeton d'accès reste alors valable une heure, le temps de rejouer l'appel
     * (idempotent) si la réponse s'est perdue. Vise le compte de la session, même s'il diffère du dernier connu.
     * Jamais de création : [RemoteError.Unauthorized] sans session.
     */
    suspend fun deleteAccount()

    /**
     * Supprime le compte du jeton [accessToken], gardé en mémoire avant une connexion à un autre compte (#87 §2.3,
     * règle 3) : l'ancien compte anonyme, une fois ses données reprises par le nouveau. Sans rafraîchissement ni
     * contrôle de la session courante. Un échec est sans conséquence (purge des inactifs à 365 jours, #68).
     */
    suspend fun deleteAccount(accessToken: String)

    // region Comptes e-mail (#87, lot 87.5)

    /**
     * Demande un code pour lier [email] au compte anonyme de la session (`updateUser({ email })`). Exige une session
     * du dernier compte connu. Un refus lève [AuthRequestError] (`422 email_exists` : adresse prise, vecteur `010`).
     */
    suspend fun linkEmail(email: String)

    /**
     * Demande un code de connexion au compte existant de [email] (`signInWithOtp`, sans création de compte). Un refus
     * lève [AuthRequestError] (`otp_disabled` : aucun compte pour cette adresse).
     */
    suspend fun signInWithEmail(email: String)

    /**
     * Vérifie le code reçu et adopte la session qu'il ouvre : le même compte pour [EmailCodePurpose.Link], celui de
     * l'adresse pour [EmailCodePurpose.SignIn] (la synchronisation reprend alors les données, `AccountRekey`). Le jeton
     * d'un compte anonyme quitté est gardé **avant** la vérification. Code faux ou expiré : [AuthRequestError].
     * [EmailCodePurpose.Review] (compte de revue des stores, #149) : comme [EmailCodePurpose.SignIn], mais le code
     * fixe est vérifié par l'Edge Function `review-sign-in`, qui renvoie la session ; un refus lève aussi
     * [AuthRequestError].
     */
    suspend fun verifyCode(
        email: String,
        code: String,
        purpose: EmailCodePurpose,
    ): VerifiedCode

    /** Écrit le prénom du compte e-mail (`profiles.display_name`), affiché aux membres de ses listes partagées. */
    suspend fun setDisplayName(name: String)

    /** Prénom du compte de la session, `null` s'il n'en a pas. */
    suspend fun displayName(): String?

    /** Adresse e-mail de la session, lue localement ; `null` pour un compte anonyme ou sans session. */
    suspend fun accountEmail(): String?

    /**
     * Déconnexion : révoque la session sur le serveur quand il répond (`/logout`, portée locale), puis vide la session
     * et le dernier compte connu comme [signOutLocally]. Hors ligne, la session est quand même vidée sur l'appareil.
     */
    suspend fun signOut()

    // endregion

    // region Partage (#87, lot 87.6) : réseau exigé, rien en file. Un refus lève [SharingRequestError].

    /**
     * Crée l'invitation de [email] (ou renouvelle son jeton) et l'envoie par e-mail : Edge Function `send-invitation`.
     * [SentInvitation.sent] faux : l'invitation existe mais l'e-mail n'est pas parti, l'app propose le lien.
     */
    suspend fun sendInvitation(
        listId: Uuid,
        email: String,
        role: ListRole,
    ): SentInvitation

    /**
     * « Copier le lien » : `create_invitation` sans e-mail. Le jeton est neuf : le lien déjà envoyé ne marche plus.
     * Renvoie le lien construit par [InvitationLinks].
     */
    suspend fun invitationLink(
        listId: Uuid,
        email: String,
        role: ListRole,
    ): String

    suspend fun revokeInvitation(id: Uuid)

    /** Rôle, propriétaire, membres et invitations vivantes. Accès perdu : [RemoteError.Forbidden] (`not allowed`). */
    suspend fun listSharing(listId: Uuid): ListSharing

    /** Invitations adressées à l'adresse vérifiée du compte. */
    suspend fun myInvitations(): List<ReceivedInvitation>

    /** Carte d'une invitation ouverte par son lien. Jamais pour un compte anonyme (le serveur le refuse). */
    suspend fun previewInvitation(token: String): InvitationPreview

    suspend fun acceptInvitation(token: String): InvitationAcceptance

    suspend fun acceptInvitation(id: Uuid): InvitationAcceptance

    suspend fun declineInvitation(id: Uuid)

    suspend fun setMemberRole(
        listId: Uuid,
        userId: Uuid,
        role: ListRole,
    )

    /** Retire un membre ; « Quitter la liste » : son propre compte. */
    suspend fun removeMember(
        listId: Uuid,
        userId: Uuid,
    )

    /** Membres de toutes les listes lisibles (`list_members`), pour les pastilles et les marques d'auteur. */
    suspend fun fetchListMembers(): List<ListMemberRow>

    /** Prénoms de ces comptes (`profiles`, lisibles entre membres d'une même liste). */
    suspend fun fetchProfiles(userIds: List<Uuid>): List<ProfileRow>

    // endregion

    // region Modération (#173) : réseau exigé, rien en file. Un refus lève [SharingRequestError].

    /**
     * Signale un contenu vu dans l'app : Edge Function `report-content` (RPC `report_content` ; l'équipe est prévenue
     * par le récapitulatif horaire). [block] : « Signaler et bloquer », refusé pour un produit.
     */
    suspend fun reportContent(
        kind: ContentReportKind,
        targetId: Uuid,
        block: Boolean,
    ): ContentReportResult

    /** Bloque un co-membre ou l'expéditeur d'une invitation reçue (RPC `block_user`, idempotente). */
    suspend fun blockUser(userId: Uuid)

    /**
     * Expéditeur d'une invitation reçue (RPC `invitation_sender`), que `my_invitations` ne donne pas : « Bloquer
     * {prénom} » le résout avant [blockUser]. `not_found` si l'invitation n'est plus adressée à ce compte.
     */
    suspend fun invitationSender(invitationId: Uuid): Uuid

    // endregion

    /**
     * Déconnexion locale, **sans appel au serveur** : la session du SDK, la session enregistrée et le dernier compte
     * connu sont vidés. Le prochain [ensureSession] adopte alors un nouveau compte sans le signaler comme un
     * changement (aucune réidentification). Le jeu de clés et la clé du Keystore restent, sauf s'ils ne
     * s'ouvrent plus : ils partent alors avec la session (`SecureStateStore.clear`).
     * @throws RemoteError.SecureStorageLocked si le stockage chiffré refuse l'effacement.
     */
    suspend fun signOutLocally()

    /** Heure du serveur (en-tête HTTP `Date`), `null` si la réponse n'en porte pas de lisible. */
    suspend fun serverDate(): Instant?

    suspend fun saveList(list: ListUpsert)

    suspend fun deleteList(id: Uuid)

    /**
     * Insertion complète d'un article jamais accusé par le serveur, idempotente (`on conflict do nothing`). `false` si
     * rien n'a été inséré (l'article existait déjà, réponse d'un envoi précédent perdue, ou il est enterré) :
     * l'appelant enchaîne alors une mise à jour de ses champs.
     */
    suspend fun insertItem(item: ListItemUpsert): Boolean

    /**
     * Met à jour les seuls champs [fields] (#87 §6.4), sans jamais insérer. `false` si aucune ligne n'a été touchée :
     * article supprimé ailleurs, ou accès perdu (la RLS filtre sans erreur) ; `fetchTombstones(ids)` tranche.
     */
    suspend fun updateItem(
        id: Uuid,
        fields: ListItemFields,
    ): Boolean

    /** `false` si aucune ligne n'a été supprimée (même ambiguïté que [updateItem]). */
    suspend fun deleteItem(id: Uuid): Boolean

    suspend fun createVisit(visit: VisitInsert)

    suspend fun insertChecks(checks: List<CheckUpload>)

    suspend fun closeVisit(
        id: Uuid,
        endedAt: Instant,
    )

    /** Ce que la RLS laisse voir d'une visite : distingue une coche tardive d'une visite d'un autre compte. */
    suspend fun visitAccess(id: Uuid): VisitAccess

    /** `updatedAfter` a un recouvrement de quelques secondes : l'appelant doit fusionner de façon idempotente. */
    suspend fun fetchLists(updatedAfter: Instant?): List<ListRow>

    suspend fun fetchItems(updatedAfter: Instant?): List<ListItemRow>

    /** Tous les articles d'une liste, sans curseur : liste nouvellement accessible, ou rechargée (`refreshAccess`). */
    suspend fun fetchItems(listId: Uuid): List<ListItemRow>

    /** Identifiants des articles d'une liste (réconciliation complète des suppressions, vecteur `007`). */
    suspend fun fetchItemIds(listId: Uuid): List<Uuid>

    /** Listes lisibles par le compte (RPC `accessible_list_ids`, vecteur `005`). */
    suspend fun accessibleListIds(): List<Uuid>

    /** Pierres tombales depuis [after] (recouvrement de quelques secondes, comme les autres curseurs). */
    suspend fun fetchTombstones(after: Instant?): List<TombstoneRow>

    /** Pierres tombales de ces articles : lève le doute après une mise à jour sans ligne (vecteur `003`). */
    suspend fun fetchTombstones(ids: List<Uuid>): List<TombstoneRow>

    suspend fun fetchCategories(): List<CategoryRow>

    suspend fun fetchProducts(): List<RemoteProduct>

    /** Produits publiés depuis [publishedSince] (#47, avec recouvrement), tous si `null`. Par défaut : filtrés ici. */
    suspend fun fetchProducts(publishedSince: Instant?): List<RemoteProduct> =
        fetchProducts().filter { publishedSince == null || (it.publishedAt ?: Instant.DISTANT_PAST) >= publishedSince }

    /**
     * Produits dépubliés depuis [since] (#138, RPC `unpublished_products`), avec le recouvrement d'une heure du
     * catalogue, tous si `null`. Triés par date de dépublication puis id. Jamais de libellé.
     */
    suspend fun fetchUnpublishedProducts(since: Instant?): List<RemoteUnpublishedProduct>

    /**
     * Produits partagés des libellés saisis librement (RPC `resolve_products`), créés au besoin par le serveur.
     * Une ligne par entrée, dans l'ordre.
     */
    suspend fun resolveProducts(items: List<ProductResolutionRequest>): List<ResolvedProductRow>

    /** La position n'est ni conservée ni journalisée ici. */
    suspend fun nearbyStores(
        lat: Double,
        lng: Double,
        radiusM: Int,
        maxResults: Int,
    ): List<NearbyStoreRow>

    /** Repli sans position (refus de localisation) : RPC `search_stores`, par nom ou adresse. */
    suspend fun searchStores(
        query: String,
        limit: Int,
    ): List<StoreSearchRow>

    /** Rayon bio d'un magasin connu par son identifiant. `null` si le serveur ne le connaît pas. */
    suspend fun storeOrganicAisle(id: Uuid): Boolean?

    /** Instantané du graphe d'un magasin, s'il diffère de [knownVersion]. Exige une session, jamais créée ici. */
    suspend fun graphSnapshot(
        storeId: Uuid,
        knownVersion: Long?,
    ): GraphSnapshotResponse
}

/** Compte d'une session enregistrée (#87) : [email] nul pour un compte anonyme. */
data class StoredSessionAccount(
    val accountId: Uuid,
    val email: String?,
)
