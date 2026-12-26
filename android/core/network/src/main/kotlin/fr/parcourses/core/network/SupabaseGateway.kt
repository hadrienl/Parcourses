package fr.parcourses.core.network

import fr.parcourses.core.model.ListRole
import fr.parcourses.core.model.MenuFavorite
import fr.parcourses.core.network.dto.CategoryRow
import fr.parcourses.core.network.dto.CheckInsert
import fr.parcourses.core.network.dto.CheckUpload
import fr.parcourses.core.network.dto.ContentReportKind
import fr.parcourses.core.network.dto.ContentReportResult
import fr.parcourses.core.network.dto.CreatedInvitation
import fr.parcourses.core.network.dto.EmailCodePurpose
import fr.parcourses.core.network.dto.FunctionError
import fr.parcourses.core.network.dto.GraphSnapshotResponse
import fr.parcourses.core.network.dto.IdRow
import fr.parcourses.core.network.dto.InvitationAcceptance
import fr.parcourses.core.network.dto.InvitationPreview
import fr.parcourses.core.network.dto.ListItemFields
import fr.parcourses.core.network.dto.ListItemRow
import fr.parcourses.core.network.dto.ListItemUpsert
import fr.parcourses.core.network.dto.ListMemberRow
import fr.parcourses.core.network.dto.ListPatch
import fr.parcourses.core.network.dto.ListRow
import fr.parcourses.core.network.dto.ListSharing
import fr.parcourses.core.network.dto.ListUpsert
import fr.parcourses.core.network.dto.NearbyStoreRow
import fr.parcourses.core.network.dto.ProductResolutionRequest
import fr.parcourses.core.network.dto.ProductRow
import fr.parcourses.core.network.dto.ProfilePatch
import fr.parcourses.core.network.dto.ProfileRow
import fr.parcourses.core.network.dto.ReceivedInvitation
import fr.parcourses.core.network.dto.RemoteProduct
import fr.parcourses.core.network.dto.RemoteUnpublishedProduct
import fr.parcourses.core.network.dto.ResolvedProductRow
import fr.parcourses.core.network.dto.ReviewSession
import fr.parcourses.core.network.dto.SentInvitation
import fr.parcourses.core.network.dto.StoreSearchRow
import fr.parcourses.core.network.dto.TableSpec
import fr.parcourses.core.network.dto.TombstoneRow
import fr.parcourses.core.network.dto.VerifiedCode
import fr.parcourses.core.network.dto.VisitAccess
import fr.parcourses.core.network.dto.VisitClose
import fr.parcourses.core.network.dto.VisitInsert
import fr.parcourses.core.network.session.SecureStateStore
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.status.SessionSource
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Les `null` sont explicites : colonnes identiques dans un lot, et une mise à jour peut vider une colonne. */
internal val RemoteJson: Json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = true
        encodeDefaults = true
    }

/**
 * Seul type de l'app qui parle à supabase-kt. Aucune opération ne crée de compte, sauf [ensureSession].
 * [deleteAccount] et [signOutLocally] servent à « Supprimer mes données » (#68).
 */
@Suppress("TooManyFunctions", "LargeClass") // seul type qui parle à supabase-kt : une méthode par appel
class SupabaseGateway internal constructor(
    private val client: SupabaseClient,
    private val store: SecureStateStore,
    private val clock: Clock = Clock.System,
    /** Liens de « Copier le lien » (#87, lot 87.6) : https sur l'hôte du build (lot 87.7), sinon le schéma de l'app. */
    private val invitationLinks: InvitationLinks = InvitationLinks(null),
    /**
     * Adresse des Edge Functions. Par défaut celle du projet ; les tests d'intégration visent `send-invitation`
     * lancée avec Deno (l'image Edge Runtime manque en local).
     */
    functionsUrl: String? = null,
    override val isAccountSuspended: StateFlow<Boolean> = MutableStateFlow(false),
) : RemoteGateway,
    SessionMaintenance,
    RealtimeSignalSource,
    AttestationGateway {
    private val functionsBase: String = (functionsUrl ?: "${client.supabaseHttpUrl}/functions/v1").trimEnd('/')

    override val menusEndpoint: String get() = "${client.supabaseHttpUrl}/functions/v1/menus-mcp"

    override suspend fun menusRequest(
        action: String,
        arguments: JsonObject,
    ): JsonObject =
        authorized {
            if (action == "invite") {
                val token = auth.currentAccessTokenOrNull() ?: throw RemoteError.Unauthorized(noLocalSession = true)
                val response =
                    client.httpClient.request("$functionsBase/send-calendar-invitation") {
                        method = HttpMethod.Post
                        header(HttpHeaders.Authorization, "Bearer $token")
                        contentType(ContentType.Application.Json)
                        setBody(arguments.toString())
                    }
                val text = response.bodyAsText()
                if (!response.status.isSuccess()) throw RemoteError.fromHttp(response.status.value)
                return@authorized RemoteJson.parseToJsonElement(text) as JsonObject
            }
            val response =
                try {
                    rest.rpc(
                        "menus_execute",
                        buildJsonObject {
                            put("p_action", action)
                            put("p_args", arguments)
                        },
                    )
                } catch (e: PostgrestRestException) {
                    // Seul refus que l'app explique à part (#235) ; les autres erreurs gardent leur forme.
                    if (e.error == MenuFavorite.LIMIT_CODE) throw RemoteError.Constraint(MenuFavorite.LIMIT_CODE, e)
                    throw e
                }
            RemoteJson.parseToJsonElement(response.data) as JsonObject
        }

    override suspend fun menuImageData(
        path: String,
        account: Uuid,
    ): ByteArray =
        authorized {
            if (userId() != account) throw RemoteError.AccountChanged()
            val token = auth.currentAccessTokenOrNull() ?: throw RemoteError.Unauthorized(noLocalSession = true)
            val response =
                client.httpClient.request(
                    "${client.supabaseHttpUrl}/storage/v1/object/authenticated/menu-images/$path",
                ) {
                    method = HttpMethod.Get
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            when {
                response.status == HttpStatusCode.OK -> response.bodyAsBytes()

                // Storage répond 400 à un fichier absent ou refusé par RLS, le vrai statut est dans le corps.
                response.status in UNREADABLE_IMAGE -> throw RemoteError.Forbidden()

                else -> throw RemoteError.fromHttp(response.status.value)
            }
        }

    override suspend fun pairingRequest(body: JsonObject): JsonObject =
        authorized {
            val token = auth.currentAccessTokenOrNull() ?: throw RemoteError.Unauthorized(noLocalSession = true)
            val response =
                client.httpClient.request("$functionsBase/oauth-pairing") {
                    method = HttpMethod.Post
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            // Un refus garde son corps : son code dit quoi afficher.
            RemoteJson.parseToJsonElement(response.bodyAsText()) as JsonObject
        }

    private val auth: Auth get() = client.auth
    private val rest: Postgrest get() = client.postgrest

    /** Une seule connexion à la fois : deux appels concurrents ne doivent pas créer deux comptes. */
    private val signInLock = Mutex()
    private val categoryLock = Mutex()
    private var categoryMap: CategoryMap? = null

    // region Session

    override suspend fun ensureSession(captchaToken: String?): Uuid =
        mapped {
            val id = currentOrNewUser(captchaToken)
            guardAccount(id)
            id
        }

    override suspend fun currentAccountId(): Uuid = mapped { resolveExistingSession() }

    override suspend fun verifySession(refresh: Boolean) {
        mapped {
            if (refresh) {
                existingSessionUser()
                auth.refreshCurrentSession()
            } else {
                resolveExistingSession()
            }
            auth.retrieveUserForCurrentSession(updateSession = false)
        }
    }

    override suspend fun sessionAccountId(): Uuid = mapped { existingSessionUser() }

    override suspend fun storedSessionAccount(): StoredSessionAccount? =
        mapped {
            // Lecture directe : `loadFromStorage` importerait la session avec rafraîchissement automatique, et
            // `currentSessionOrNull` resterait nul pendant un rafraîchissement d'arrière-plan.
            val session = store.read().session ?: return@mapped null
            // Session sans utilisateur : rien ne permet de conclure, l'appelant garde son drapeau.
            val user = session.user ?: throw RemoteError.Unexpected()
            StoredSessionAccount(
                Uuid.parse(user.id),
                user.email?.takeIf { it.isNotBlank() && user.isAnonymous != true },
            )
        }

    override suspend fun acknowledgeAccount(id: Uuid) {
        mapped { store.update { it.copy(lastAccountId = id.toString()) } }
    }

    override suspend fun deleteAccount() {
        mapped {
            // Sans garde du dernier compte : c'est le compte de la session qu'on supprime, quel qu'il soit.
            existingSessionUser()
            auth.refreshCurrentSession()
            // Réponse 204 sans corps : rien à décoder.
            rest.rpc("delete_my_account", buildJsonObject {})
        }
    }

    override suspend fun signOutLocally() {
        mapped {
            // Sous le verrou de connexion : aucun compte ne se crée pendant la déconnexion.
            signInLock.withLock {
                forgetSession()
            }
        }
    }

    override suspend fun deleteAccount(accessToken: String) {
        mapped {
            // Hors du client authentifié : la session courante est celle du nouveau compte, ce jeton vise l'ancien.
            val response =
                client.httpClient.request("${client.supabaseHttpUrl}/rest/v1/rpc/delete_my_account") {
                    method = HttpMethod.Post
                    header(HttpHeaders.Authorization, "Bearer $accessToken")
                    contentType(ContentType.Application.Json)
                    setBody("{}")
                }
            if (!response.status.isSuccess()) throw RemoteError.fromHttp(response.status.value)
        }
    }

    override suspend fun linkEmail(email: String) {
        mapped {
            // La session du dernier compte connu : c'est elle qui reçoit l'adresse.
            resolveExistingSession()
            authRequest { auth.updateUser { this.email = email } }
        }
    }

    override suspend fun signInWithEmail(email: String) {
        mapped {
            authRequest {
                auth.signInWith(OTP) {
                    this.email = email
                    // Un compte ne naît qu'anonyme (87.1) : la connexion ne vise qu'un compte existant.
                    createUser = false
                }
            }
        }
    }

    override suspend fun verifyCode(
        email: String,
        code: String,
        purpose: EmailCodePurpose,
    ): VerifiedCode =
        mapped {
            // Sous le verrou de connexion : aucun compte anonyme ne se crée pendant l'adoption de la session.
            signInLock.withLock {
                store.checkWritable()
                if (auth.currentSessionOrNull() == null) auth.loadFromStorage()
                // Avant la vérification : la session anonyme quittée ne sera plus lisible ensuite.
                val previous = auth.currentUserOrNull()
                // `currentAccessTokenOrNull` ne regarde pas l'échéance (supabase-kt 3.8) : un jeton bientôt expiré est
                // d'abord rafraîchi, pour que `deleteAccount` le reçoive valable.
                val previousToken = if (previous?.isAnonymous == true) keptAnonymousToken() else null
                // La session ouverte par le code est importée par le SDK, puis enregistrée chiffrée. Pas de garde du
                // dernier compte : un autre compte est attendu après `SignIn` et `Review`, la synchronisation le
                // reprendra.
                openCodeSession(email, code, purpose)
                if (auth.currentSessionOrNull() == null) throw RemoteError.Unauthorized()
                val id = userId()
                VerifiedCode(id, previousToken.takeIf { previous?.id != id.toString() })
            }
        }

    override suspend fun setDisplayName(name: String) {
        authorized {
            val body = RemoteJson.encodeToJsonElement(ProfilePatch.serializer(), ProfilePatch(name))
            val updated =
                rest
                    .from(ProfileRow.spec.table)
                    .update(body) {
                        select(Columns.list("user_id"))
                        filter { eq("user_id", userId().toString()) }
                    }.data
            // `user_id` prend `auth.uid()` par défaut côté serveur.
            if (isEmptyResult(updated)) rest.from(ProfileRow.spec.table).insert(body)
        }
    }

    override suspend fun displayName(): String? =
        authorized {
            val data =
                rest
                    .from(ProfileRow.spec.table)
                    .select(Columns.list("display_name")) { filter { eq("user_id", userId().toString()) } }
                    .data
            val row = (RemoteJson.parseToJsonElement(data) as? JsonArray)?.firstOrNull() as? JsonObject
            (row?.get("display_name") as? JsonPrimitive)?.content
        }

    override suspend fun accountEmail(): String? =
        mapped {
            if (auth.currentSessionOrNull() == null) auth.loadFromStorage()
            auth.currentUserOrNull()?.email?.takeIf { it.isNotBlank() }
        }

    @Suppress("TooGenericExceptionCaught") // Hors ligne ou serveur en panne : la session est vidée quand même.
    override suspend fun signOut() {
        mapped {
            signInLock.withLock {
                try {
                    auth.signOut(SignOutScope.LOCAL)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Le jeton de rafraîchissement expirera seul : rien ne le garde plus sur l'appareil.
                }
                forgetSession()
            }
        }
    }

    /**
     * Session et dernier compte oubliés, même si la clé ne s'ouvre plus. D'abord l'arrêt du rafraîchissement
     * automatique : un rafraîchissement en vol réécrirait la session après son effacement, et sans dernier compte connu
     * elle serait adoptée au lancement suivant. Puis le stockage : `clearSession` passe par
     * `SessionManager.deleteSession`, qui relit le stockage et échouerait sur une clé illisible. Enfin `clearSession`
     * vide la session en mémoire, sans réseau (au contraire de `signOut(SignOutScope.LOCAL)`, qui appelle `/logout`).
     */
    private suspend fun forgetSession() {
        auth.stopAutoRefreshForCurrentSession()
        store.clear()
        auth.clearSession()
    }

    /**
     * Jeton de l'anonyme quitté, rafraîchi au mieux s'il expire bientôt. Un échec ne fait jamais échouer un code
     * valable : jeton nul, l'ancien compte partira avec la purge des inactifs (#68).
     */
    @Suppress("TooGenericExceptionCaught") // Au mieux : toute panne donne un jeton nul.
    private suspend fun keptAnonymousToken(): String? =
        try {
            refreshIfExpiring(KEPT_TOKEN_MARGIN)
            auth.currentAccessTokenOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    /** Session du code saisi : vérifié par GoTrue, ou par `review-sign-in` pour le compte de revue (#149). */
    private suspend fun openCodeSession(
        email: String,
        code: String,
        purpose: EmailCodePurpose,
    ) {
        val type =
            when (purpose) {
                EmailCodePurpose.Link -> OtpType.Email.EMAIL_CHANGE

                EmailCodePurpose.SignIn -> OtpType.Email.EMAIL

                // Compte de revue des stores (#149) : code fixe vérifié par `review-sign-in`, pas par GoTrue.
                EmailCodePurpose.Review -> return reviewSignIn(email, code)
            }
        authRequest { auth.verifyEmailOtp(type = type, email = email, token = code) }
    }

    /**
     * Compte de revue des stores (#149) : l'Edge Function `review-sign-in` vérifie le code fixe et renvoie une session.
     * Elle est appelée avec la seule clé publique, sans jeton d'utilisateur. Tout refus (`400 invalid_code`,
     * `invalid_body`, `405`, `500 internal`) devient [AuthRequestError] (statut et champ `error`), classé comme un
     * refus de GoTrue ; le réseau est classé par `mapped`. La session est ensuite importée comme celle d'un code
     * e-mail : enregistrée chiffrée par le gestionnaire de session, rafraîchie par le SDK.
     */
    private suspend fun reviewSignIn(
        email: String,
        code: String,
    ) {
        val body =
            buildJsonObject {
                put("email", email)
                put("code", code)
            }
        val response =
            client.httpClient.request("$functionsBase/review-sign-in") {
                method = HttpMethod.Post
                // supabase-kt ajoute aussi la clé par défaut : même valeur, l'en-tête reste unique (`DefaultRequest`).
                header(API_KEY_HEADER, client.supabaseKey)
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val error = runCatching { RemoteJson.decodeFromString(FunctionError.serializer(), text) }.getOrNull()
            throw AuthRequestError(response.status.value, error?.error)
        }
        // Réponse illisible : `SerializationException`, classée `Unexpected` par `mapped`.
        val granted = RemoteJson.decodeFromString(ReviewSession.serializer(), text)
        // Le compte de la session vient de `/user` avec le nouveau jeton (lu ensuite par `userId`).
        val user = auth.retrieveUser(granted.accessToken)
        if (!user.id.equals(granted.userId, ignoreCase = true)) throw RemoteError.Unexpected()
        auth.importSession(granted.toUserSession(user), source = SessionSource.External)
    }

    /** Un refus de GoTrue devient [AuthRequestError] (statut et code) ; le reste (réseau…) est classé par `mapped`. */
    private suspend fun <T> authRequest(request: suspend () -> T): T =
        try {
            request()
        } catch (e: AuthRestException) {
            throw AuthRequestError(e.statusCode, e.errorCode?.value ?: e.error, e)
        }

    override val isSessionStorageStuck: StateFlow<Boolean> get() = store.isStuck

    override suspend fun resetSession(): Boolean =
        mapped {
            // Sous le verrou de connexion : aucun compte ne se crée pendant la réinitialisation.
            signInLock.withLock {
                val reset = store.resetSession()
                // Après le stockage : effacée d'abord, la session du SDK serait réécrite dans l'ancien stockage.
                if (reset) auth.clearSession()
                reset
            }
        }

    override suspend fun serverDate(): Instant? =
        authorized {
            // Lecture minimale : seul l'en-tête compte, et il prouve que PostgREST répond.
            val result = rest.from(CategoryRow.spec.table).select(Columns.list("id")) { limit(1) }
            result.headers["Date"]?.let(::parseHttpDate)
        }

    /** Compte de la session après contrôle du dernier compte connu. */
    private suspend fun resolveExistingSession(): Uuid {
        val id = existingSessionUser()
        guardAccount(id)
        return id
    }

    private suspend fun guardAccount(id: Uuid) {
        val known = store.read().lastAccountId
        if (known == null) {
            store.update { it.copy(lastAccountId = id.toString()) }
        } else if (known != id.toString()) {
            throw RemoteError.AccountChanged()
        }
    }

    private suspend fun existingSessionUser(): Uuid {
        // Charge la session depuis le stockage chiffré si l'auto-chargement n'a pas (encore) abouti, par
        // exemple dans un travail d'arrière-plan.
        if (auth.currentSessionOrNull() == null) auth.loadFromStorage()
        if (auth.currentSessionOrNull() == null) {
            // Stockage inaccessible : `currentSessionOrNull` est nul alors que la session existe.
            store.read()
            throw RemoteError.Unauthorized(noLocalSession = true)
        }
        refreshIfExpiring()
        return userId()
    }

    private suspend fun refreshIfExpiring(margin: Duration = REFRESH_MARGIN) {
        val session = auth.currentSessionOrNull() ?: return
        // Hors premier plan, le rafraîchissement automatique de la bibliothèque est arrêté.
        if (session.expiresAt - margin <= clock.now()) auth.refreshCurrentSession()
    }

    private fun userId(): Uuid {
        val id = auth.currentUserOrNull()?.id ?: throw RemoteError.Unauthorized(noLocalSession = true)
        return Uuid.parse(id)
    }

    private suspend fun currentOrNewUser(captchaToken: String?): Uuid {
        existingOrNull()?.let { return it }
        return signInLock.withLock {
            // Un appel concurrent a pu créer le compte pendant l'attente.
            existingOrNull()?.let { return@withLock it }
            // Stockage inaccessible (démarrage direct, clé indisponible) : on échoue ici, avant de créer un compte
            // dont la session ne pourrait pas être enregistrée (compte orphelin).
            store.checkWritable()
            auth.signInAnonymously(captchaToken = captchaToken)
            if (auth.currentSessionOrNull() == null) throw RemoteError.Unauthorized()
            userId()
        }
    }

    /** Session valable, ou `null` si elle a disparu pour de bon (seul cas où un nouveau compte est légitime). */
    private suspend fun existingOrNull(): Uuid? =
        try {
            existingSessionUser()
        } catch (e: RemoteError.Unauthorized) {
            // Le SDK garde la session sur certains échecs : on ne crée un compte que si elle a disparu.
            if (auth.currentSessionOrNull() == null) null else throw e
        } catch (e: io.github.jan.supabase.auth.exception.AuthRestException) {
            if (e.isSessionGone() && auth.currentSessionOrNull() == null) null else throw e
        }

    // endregion

    // region Listes et articles

    override suspend fun saveList(list: ListUpsert) {
        authorized {
            val updated =
                rest
                    .from(ListUpsert.spec.table)
                    .update(RemoteJson.encodeToJsonElement(ListPatch.serializer(), ListPatch(list.name))) {
                        select(Columns.list("id"))
                        filter { eq("id", list.id.toString()) }
                    }.data
            if (isEmptyResult(updated)) insertIgnoringDuplicates(ListUpsert.spec, listOf(list))
        }
    }

    override suspend fun deleteList(id: Uuid) {
        authorized { rest.from(ListUpsert.spec.table).delete { filter { eq("id", id.toString()) } } }
    }

    override suspend fun insertItem(item: ListItemUpsert): Boolean =
        authorized {
            val body = RemoteJson.encodeToJsonElement(ListSerializer(ListItemUpsert.serializer()), listOf(item))
            // `on conflict do nothing returning id` : une ligne rendue = insérée ; aucune = déjà là, ou enterrée.
            val inserted =
                rest
                    .from(ListItemUpsert.spec.table)
                    .upsert(body as JsonArray) {
                        onConflict = "id"
                        ignoreDuplicates = true
                        select(Columns.list("id"))
                    }.data
            !isEmptyResult(inserted)
        }

    override suspend fun updateItem(
        id: Uuid,
        fields: ListItemFields,
    ): Boolean =
        authorized {
            val updated =
                rest
                    .from(ListItemUpsert.spec.table)
                    .update(fields.toJson()) {
                        select(Columns.list("id"))
                        filter { eq("id", id.toString()) }
                    }.data
            !isEmptyResult(updated)
        }

    override suspend fun deleteItem(id: Uuid): Boolean =
        authorized {
            val deleted =
                rest
                    .from(ListItemUpsert.spec.table)
                    .delete {
                        select(Columns.list("id"))
                        filter { eq("id", id.toString()) }
                    }.data
            !isEmptyResult(deleted)
        }

    // endregion

    // region Visites et coches

    override suspend fun createVisit(visit: VisitInsert) {
        authorized { insertIgnoringDuplicates(VisitInsert.spec, listOf(visit)) }
    }

    override suspend fun insertChecks(checks: List<CheckUpload>) {
        if (checks.isEmpty()) return
        authorized { insertIgnoringDuplicates(CheckInsert.spec, wireChecks(checks)) }
    }

    private suspend fun wireChecks(checks: List<CheckUpload>): List<CheckInsert> =
        checks.map { check ->
            when (val target = check.target) {
                is CheckUpload.Target.Product -> {
                    CheckInsert.forProduct(check.id, check.visitId, target.id, check.checkedAt)
                }

                is CheckUpload.Target.Category -> {
                    CheckInsert.forCategory(check.id, check.visitId, remoteCategoryId(target.slug), check.checkedAt)
                }
            }
        }

    private suspend fun remoteCategoryId(slug: String): Short {
        var map = currentCategoryMap()
        if (map.shouldReload(slug, clock.now())) {
            map = reloadCategoryMap()
            if (map.remoteId(slug) == null) map.markMissing(slug, clock.now())
        }
        return map.remoteId(slug) ?: throw RemoteError.UnknownCategory(slug)
    }

    /** Sans effet si la visite est déjà close : la RLS ne laisse voir que les visites ouvertes. */
    override suspend fun closeVisit(
        id: Uuid,
        endedAt: Instant,
    ) {
        authorized {
            rest
                .from(VisitInsert.spec.table)
                .update(RemoteJson.encodeToJsonElement(VisitClose.serializer(), VisitClose(endedAt))) {
                    filter {
                        eq("id", id.toString())
                        exact("ended_at", null)
                    }
                }
        }
    }

    override suspend fun visitAccess(id: Uuid): VisitAccess =
        authorized {
            val data =
                rest
                    .from(VisitInsert.spec.table)
                    .select(Columns.list("ended_at")) { filter { eq("id", id.toString()) } }
                    .data
            val row =
                (RemoteJson.parseToJsonElement(data) as JsonArray).firstOrNull() as? JsonObject
                    ?: return@authorized VisitAccess.NotVisible
            if (row["ended_at"] is kotlinx.serialization.json.JsonNull) VisitAccess.Open else VisitAccess.Closed
        }

    // endregion

    // region Lecture

    override suspend fun fetchLists(updatedAfter: Instant?): List<ListRow> = fetchUpdated(ListRow.spec, updatedAfter)

    override suspend fun fetchItems(updatedAfter: Instant?): List<ListItemRow> =
        fetchUpdated(ListItemRow.spec, updatedAfter)

    override suspend fun fetchItems(listId: Uuid): List<ListItemRow> =
        authorized {
            fetchAllPages(ListItemRow.serializer()) { from, to ->
                rest
                    .from(ListItemRow.spec.table)
                    .select(Columns.raw(ListItemRow.spec.selection)) {
                        filter { eq("list_id", listId.toString()) }
                        order("id", Order.ASCENDING)
                        range(from, to)
                    }.data
            }
        }

    override suspend fun fetchItemIds(listId: Uuid): List<Uuid> =
        authorized {
            fetchAllPages(IdRow.serializer()) { from, to ->
                rest
                    .from(ListItemRow.spec.table)
                    .select(Columns.list("id")) {
                        filter { eq("list_id", listId.toString()) }
                        order("id", Order.ASCENDING)
                        range(from, to)
                    }.data
            }.map { it.id }
        }

    override suspend fun accessibleListIds(): List<Uuid> =
        authorized {
            decodeRpc("accessible_list_ids", buildJsonObject {}, ListSerializer(IdRow.serializer())).map { it.id }
        }

    override suspend fun fetchTombstones(after: Instant?): List<TombstoneRow> =
        authorized {
            fetchAllPages(TombstoneRow.serializer()) { from, to ->
                rest
                    .from(TombstoneRow.spec.table)
                    .select(Columns.raw(TombstoneRow.spec.selection)) {
                        if (after != null) filter { gte("deleted_at", (after - CURSOR_OVERLAP).toString()) }
                        order("deleted_at", Order.ASCENDING)
                        order("id", Order.ASCENDING)
                        range(from, to)
                    }.data
            }
        }

    override suspend fun fetchTombstones(ids: List<Uuid>): List<TombstoneRow> {
        if (ids.isEmpty()) return emptyList()
        return authorized {
            // Par paquets : la liste part dans l'URL.
            ids.distinct().chunked(ID_BATCH).flatMap { batch ->
                val data =
                    rest
                        .from(TombstoneRow.spec.table)
                        .select(Columns.raw(TombstoneRow.spec.selection)) {
                            filter { isIn("id", batch.map(Uuid::toString)) }
                        }.data
                RemoteJson.decodeFromString(ListSerializer(TombstoneRow.serializer()), data)
            }
        }
    }

    override suspend fun fetchCategories(): List<CategoryRow> = authorized { loadCategories() }

    override suspend fun fetchProducts(): List<RemoteProduct> = fetchProducts(publishedSince = null)

    /**
     * [publishedSince] : produits publiés depuis cette date (#47), avec un recouvrement d'une heure (une publication
     * datée du début de sa transaction peut valider après la lecture). `null` : tout le catalogue publié.
     */
    override suspend fun fetchProducts(publishedSince: Instant?): List<RemoteProduct> =
        authorized {
            val rows =
                fetchAllPages(ProductRow.serializer()) { from, to ->
                    rest
                        .from(ProductRow.spec.table)
                        .select(Columns.raw(ProductRow.spec.selection)) {
                            if (publishedSince != null) {
                                filter { gte("published_at", (publishedSince - CATALOG_OVERLAP).toString()) }
                            }
                            order("id", Order.ASCENDING)
                            range(from, to)
                        }.data
                }
            var map = currentCategoryMap()
            if (rows.any { row -> row.categoryId?.let { map.slug(it) } == null && row.categoryId != null }) {
                map = reloadCategoryMap()
            }
            rows.map { row ->
                val slug =
                    row.categoryId?.let { map.slug(it) ?: throw RemoteError.UnknownCategory(it.toString()) }
                RemoteProduct(row.id, row.name, row.normalizedName, slug, row.offCode, row.createdAt, row.publishedAt)
            }
        }

    /**
     * [since] : dépublications depuis cette date (#138), avec le même recouvrement d'une heure que les publications.
     * `null` : toutes. Paginé comme le catalogue : `max_rows` s'applique aussi aux fonctions qui renvoient une table.
     */
    override suspend fun fetchUnpublishedProducts(since: Instant?): List<RemoteUnpublishedProduct> {
        val parameters =
            buildJsonObject {
                put("p_since", since?.let { (it - CATALOG_OVERLAP).toString() })
            }
        return authorized {
            fetchAllPages(RemoteUnpublishedProduct.serializer()) { from, to ->
                rest
                    .rpc("unpublished_products", parameters) {
                        // Ordre redit ici : c'est lui qui rend les pages disjointes, pas celui du corps de la fonction.
                        order("unpublished_at", Order.ASCENDING)
                        order("id", Order.ASCENDING)
                        range(from, to)
                    }.data
            }
        }
    }

    override suspend fun resolveProducts(items: List<ProductResolutionRequest>): List<ResolvedProductRow> {
        if (items.isEmpty()) return emptyList()
        val parameters =
            buildJsonObject {
                put(
                    "p_items",
                    RemoteJson.encodeToJsonElement(ListSerializer(ProductResolutionRequest.serializer()), items),
                )
            }
        return authorized { decodeRpc("resolve_products", parameters, ListSerializer(ResolvedProductRow.serializer())) }
    }

    override suspend fun nearbyStores(
        lat: Double,
        lng: Double,
        radiusM: Int,
        maxResults: Int,
    ): List<NearbyStoreRow> {
        val parameters =
            buildJsonObject {
                put("lat", lat)
                put("lng", lng)
                put("radius_m", radiusM)
                put("max_results", maxResults)
            }
        return authorized { decodeRpc("nearby_stores", parameters, ListSerializer(NearbyStoreRow.serializer())) }
    }

    override suspend fun searchStores(
        query: String,
        limit: Int,
    ): List<StoreSearchRow> {
        val parameters =
            buildJsonObject {
                put("q", query)
                put("max_results", limit)
            }
        return authorized { decodeRpc("search_stores", parameters, ListSerializer(StoreSearchRow.serializer())) }
    }

    override suspend fun storeOrganicAisle(id: Uuid): Boolean? =
        authorized {
            val data =
                rest
                    .from("stores")
                    .select(Columns.list("organic_aisle")) { filter { eq("id", id.toString()) } }
                    .data
            val row = (RemoteJson.parseToJsonElement(data) as JsonArray).firstOrNull() as? JsonObject
            (row?.get("organic_aisle") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull()
        }

    override suspend fun graphSnapshot(
        storeId: Uuid,
        knownVersion: Long?,
    ): GraphSnapshotResponse {
        val parameters =
            buildJsonObject {
                put("p_store_id", storeId.toString())
                put("p_known_version", knownVersion)
            }
        return authorized { GraphSnapshotResponse.parse(rest.rpc("store_graph_snapshot", parameters).data) }
    }

    // endregion

    // region Partage (#87, lot 87.6)

    override suspend fun sendInvitation(
        listId: Uuid,
        email: String,
        role: ListRole,
    ): SentInvitation =
        authorized {
            val token = auth.currentAccessTokenOrNull() ?: throw RemoteError.Unauthorized(noLocalSession = true)
            val body =
                buildJsonObject {
                    put("list_id", listId.toString())
                    put("email", email)
                    put("role", role.wireName)
                }
            // Hors du client PostgREST : l'Edge Function reçoit le JWT de l'utilisateur et appelle la RPC avec lui.
            val response =
                client.httpClient.request("$functionsBase/send-invitation") {
                    method = HttpMethod.Post
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                val error = runCatching { RemoteJson.decodeFromString(FunctionError.serializer(), text) }.getOrNull()
                // Passerelle ou fonction absente, sans corps lisible : erreur du serveur, réessayable à la main.
                throw error?.error?.let { SharingRequestError(it) } ?: RemoteError.fromHttp(response.status.value)
            }
            RemoteJson.decodeFromString(SentInvitation.serializer(), text)
        }

    override suspend fun invitationLink(
        listId: Uuid,
        email: String,
        role: ListRole,
    ): String =
        sharingRpc {
            val parameters =
                buildJsonObject {
                    put("p_list_id", listId.toString())
                    put("p_email", email)
                    put("p_role", role.wireName)
                    put("p_send_email", false)
                }
            val rows = decodeRpc("create_invitation", parameters, ListSerializer(CreatedInvitation.serializer()))
            invitationLinks.link(rows.firstOrNull()?.token ?: throw RemoteError.Unexpected())
        }

    override suspend fun revokeInvitation(id: Uuid) {
        sharingRpc { rest.rpc("revoke_invitation", buildJsonObject { put("p_invitation_id", id.toString()) }) }
    }

    override suspend fun listSharing(listId: Uuid): ListSharing =
        sharingRpc {
            decodeRpc("list_sharing", buildJsonObject { put("p_list_id", listId.toString()) }, ListSharing.serializer())
        }

    override suspend fun myInvitations(): List<ReceivedInvitation> =
        sharingRpc { decodeRpc("my_invitations", buildJsonObject {}, ListSerializer(ReceivedInvitation.serializer())) }

    override suspend fun previewInvitation(token: String): InvitationPreview =
        sharingRpc {
            decodeRpc(
                "preview_invitation",
                buildJsonObject { put("p_token", token) },
                ListSerializer(InvitationPreview.serializer()),
            ).firstOrNull() ?: InvitationPreview(status = "invalid")
        }

    override suspend fun acceptInvitation(token: String): InvitationAcceptance =
        accept(buildJsonObject { put("p_token", token) })

    override suspend fun acceptInvitation(id: Uuid): InvitationAcceptance =
        accept(buildJsonObject { put("p_invitation_id", id.toString()) })

    private suspend fun accept(parameters: JsonObject): InvitationAcceptance =
        sharingRpc {
            decodeRpc("accept_invitation", parameters, ListSerializer(InvitationAcceptance.serializer())).firstOrNull()
                ?: InvitationAcceptance(status = "invalid")
        }

    override suspend fun declineInvitation(id: Uuid) {
        sharingRpc { rest.rpc("decline_invitation", buildJsonObject { put("p_invitation_id", id.toString()) }) }
    }

    override suspend fun setMemberRole(
        listId: Uuid,
        userId: Uuid,
        role: ListRole,
    ) {
        val parameters =
            buildJsonObject {
                put("p_list_id", listId.toString())
                put("p_user_id", userId.toString())
                put("p_role", role.wireName)
            }
        sharingRpc { rest.rpc("set_member_role", parameters) }
    }

    override suspend fun removeMember(
        listId: Uuid,
        userId: Uuid,
    ) {
        val parameters =
            buildJsonObject {
                put("p_list_id", listId.toString())
                put("p_user_id", userId.toString())
            }
        sharingRpc { rest.rpc("remove_member", parameters) }
    }

    override suspend fun fetchListMembers(): List<ListMemberRow> =
        authorized {
            fetchAllPages(ListMemberRow.serializer()) { from, to ->
                rest
                    .from(ListMemberRow.spec.table)
                    .select(Columns.raw(ListMemberRow.spec.selection)) {
                        order("list_id", Order.ASCENDING)
                        order("user_id", Order.ASCENDING)
                        range(from, to)
                    }.data
            }
        }

    override suspend fun fetchProfiles(userIds: List<Uuid>): List<ProfileRow> {
        if (userIds.isEmpty()) return emptyList()
        return authorized {
            userIds.distinct().chunked(ID_BATCH).flatMap { batch ->
                val data =
                    rest
                        .from(ProfileRow.spec.table)
                        .select(Columns.raw(ProfileRow.spec.selection)) {
                            filter { isIn("user_id", batch.map(Uuid::toString)) }
                        }.data
                RemoteJson.decodeFromString(ListSerializer(ProfileRow.serializer()), data)
            }
        }
    }

    /**
     * Canal privé `user:<uid>` (#87 §6.2) : un événement à chaque (re)jonction, puis les signaux `changed`. Le canal
     * est retiré à l'annulation, et le WebSocket se ferme avec le dernier canal.
     */
    override fun signals(userId: Uuid): Flow<RealtimeEvent> =
        channelFlow {
            val channel: RealtimeChannel = client.channel("user:$userId") { isPrivate = true }
            try {
                launch {
                    channel.status
                        .filter { it == RealtimeChannel.Status.SUBSCRIBED }
                        .collect { send(RealtimeEvent.Subscribed) }
                }
                launch {
                    channel.broadcastFlow<JsonObject>(SIGNAL_EVENT).collect { payload -> send(signalOf(payload)) }
                }
                channel.subscribe(blockUntilSubscribed = false)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { runCatching { client.realtime.removeChannel(channel) } }
            }
        }

    // region Modération (#173)

    override suspend fun reportContent(
        kind: ContentReportKind,
        targetId: Uuid,
        block: Boolean,
    ): ContentReportResult =
        authorized {
            val token = auth.currentAccessTokenOrNull() ?: throw RemoteError.Unauthorized(noLocalSession = true)
            val body =
                buildJsonObject {
                    put("kind", kind.wireName)
                    put("target_id", targetId.toString())
                    put("block", block)
                }
            // Comme `send-invitation` : la fonction appelle la RPC avec le JWT de l'utilisateur.
            val response =
                client.httpClient.request("$functionsBase/report-content") {
                    method = HttpMethod.Post
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                val error = runCatching { RemoteJson.decodeFromString(FunctionError.serializer(), text) }.getOrNull()
                throw error?.error?.let { SharingRequestError(it) } ?: RemoteError.fromHttp(response.status.value)
            }
            RemoteJson.decodeFromString(ContentReportResult.serializer(), text)
        }

    override suspend fun blockUser(userId: Uuid) {
        sharingRpc { rest.rpc("block_user", buildJsonObject { put("p_user_id", userId.toString()) }) }
    }

    override suspend fun invitationSender(invitationId: Uuid): Uuid =
        sharingRpc {
            val parameters = buildJsonObject { put("p_invitation_id", invitationId.toString()) }
            Uuid.parse(decodeRpc("invitation_sender", parameters, String.serializer()))
        }

    // endregion

    /** Erreurs des RPC du partage : message stable (`P0001`) en [SharingRequestError], `42501` en `Forbidden`. */
    private suspend fun <T> sharingRpc(operation: suspend () -> T): T =
        authorized {
            try {
                operation()
            } catch (e: PostgrestRestException) {
                throw if (e.code == RAISED_EXCEPTION) SharingRequestError(e.error, e) else e
            }
        }

    // endregion

    // region Attestation d'appareil (#137)

    override suspend fun attestationAccount(): AttestationAccount =
        mapped {
            val id = resolveExistingSession()
            // `is_anonymous` absent : traité comme un compte e-mail, rien ne part chez Google.
            AttestationAccount(id, isAnonymous = auth.currentUserOrNull()?.isAnonymous == true)
        }

    override suspend fun attestationChallenge(): AttestationReply =
        attestDevice(
            buildJsonObject {
                put("step", "challenge")
                put("platform", ATTESTATION_PLATFORM)
            },
        )

    override suspend fun verifyAttestation(
        challenge: String,
        token: String,
    ): AttestationReply =
        attestDevice(
            buildJsonObject {
                put("step", "verify")
                put("platform", ATTESTATION_PLATFORM)
                put("challenge", challenge)
                put("token", token)
            },
        )

    /**
     * Comme `send-invitation` : hors du client PostgREST, avec le JWT de l'utilisateur. Toute réponse HTTP est rendue
     * telle quelle, avec les champs lisibles du corps ; seule l'absence de réponse lève (`RemoteError.Network`).
     */
    private suspend fun attestDevice(body: JsonObject): AttestationReply =
        authorized {
            val token = auth.currentAccessTokenOrNull() ?: throw RemoteError.Unauthorized(noLocalSession = true)
            val response =
                client.httpClient.request("$functionsBase/attest-device") {
                    method = HttpMethod.Post
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            val text = response.bodyAsText()
            val fields = runCatching { RemoteJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            AttestationReply(
                httpStatus = response.status.value,
                status = fields.stringField("status"),
                error = fields.stringField("error"),
                challenge = fields.stringField("challenge"),
            )
        }

    private fun JsonObject?.stringField(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    // endregion

    // region Outils

    private suspend fun loadCategories(): List<CategoryRow> {
        val data =
            rest
                .from(CategoryRow.spec.table)
                .select(Columns.raw(CategoryRow.spec.selection)) { order("default_rank", Order.ASCENDING) }
                .data
        val rows = RemoteJson.decodeFromString(ListSerializer(CategoryRow.serializer()), data)
        categoryLock.withLock { categoryMap = CategoryMap(rows, categoryMap?.missingSlugs.orEmpty()) }
        return rows
    }

    private suspend fun currentCategoryMap(): CategoryMap = categoryLock.withLock { categoryMap } ?: reloadCategoryMap()

    private suspend fun reloadCategoryMap(): CategoryMap {
        loadCategories()
        return categoryLock.withLock { categoryMap } ?: error("categories")
    }

    private suspend fun <T : Any> fetchUpdated(
        spec: TableSpec<T>,
        updatedAfter: Instant?,
    ): List<T> =
        authorized {
            fetchAllPages(spec.serializer) { from, to ->
                rest
                    .from(spec.table)
                    .select(Columns.raw(spec.selection)) {
                        if (updatedAfter != null) {
                            filter { gte("updated_at", (updatedAfter - CURSOR_OVERLAP).toString()) }
                        }
                        // `id` départage les lignes de même date : sans lui, une page pourrait en sauter.
                        order("updated_at", Order.ASCENDING)
                        order("id", Order.ASCENDING)
                        range(from, to)
                    }.data
            }
        }

    private suspend fun <T> fetchAllPages(
        serializer: KSerializer<T>,
        page: suspend (from: Long, to: Long) -> String,
    ): List<T> {
        val rows = mutableListOf<T>()
        while (true) {
            val next =
                RemoteJson.decodeFromString(
                    ListSerializer(serializer),
                    page(rows.size.toLong(), rows.size + PAGE_SIZE - 1L),
                )
            if (next.isEmpty()) return rows
            rows += next
        }
    }

    private suspend fun <T> decodeRpc(
        function: String,
        parameters: JsonObject,
        serializer: KSerializer<T>,
    ): T = RemoteJson.decodeFromString(serializer, rest.rpc(function, parameters).data)

    /** `on conflict (id) do nothing` : un renvoi après une perte de réseau ne crée pas de doublon. */
    private suspend fun <T : Any> insertIgnoringDuplicates(
        spec: TableSpec<T>,
        values: List<T>,
    ) {
        val body = RemoteJson.encodeToJsonElement(ListSerializer(spec.serializer), values) as JsonArray
        rest.from(spec.table).upsert(body) {
            onConflict = "id"
            ignoreDuplicates = true
        }
    }

    private fun isEmptyResult(data: String): Boolean =
        (RemoteJson.parseToJsonElement(data.ifBlank { "[]" }) as? JsonArray)?.isEmpty() ?: true

    /** Toute requête passe par une session valide du même compte, puis ses erreurs sont classées. */
    private suspend fun <T> authorized(operation: suspend () -> T): T =
        mapped {
            // Jamais de compte créé ici : sans session, l'appelant reçoit `Unauthorized` et attend.
            resolveExistingSession()
            operation()
        }

    // endregion

    private companion object {
        /** `max_rows` côté serveur. La pagination avance du nombre de lignes reçues. */
        const val PAGE_SIZE = 1000

        /** Identifiants par requête `id=in.(…)` : l'URL reste courte. */
        const val ID_BATCH = 100

        /** Recouvrement du curseur : deux transactions proches peuvent valider dans le désordre. */
        val CURSOR_OVERLAP = 5.seconds

        /** Recouvrement du curseur du catalogue (#47) : une publication nocturne peut durer plus longtemps. */
        val CATALOG_OVERLAP = 1.hours

        /** Message `raise exception '…'` sans code : les erreurs stables du partage (`invalid_email`…). */
        const val RAISED_EXCEPTION = "P0001"

        /** En-tête de la clé publique (Kong, Edge Functions). */
        const val API_KEY_HEADER = "apikey"

        /** Photo de recette absente, ou illisible pour ce compte. */
        val UNREADABLE_IMAGE = setOf(HttpStatusCode.BadRequest, HttpStatusCode.Forbidden, HttpStatusCode.NotFound)

        /** Plateforme annoncée à `attest-device` (#137). */
        const val ATTESTATION_PLATFORM = "android"

        /** Événement Broadcast des signaux du partage (lot 87.2). */
        const val SIGNAL_EVENT = "changed"

        /** Rafraîchit un peu avant l'expiration pour qu'une requête en cours ne parte pas avec un jeton périmé. */
        val REFRESH_MARGIN = 30.seconds

        /** Jeton de l'ancien anonyme gardé pour sa suppression : valable encore au moins ce délai. */
        val KEPT_TOKEN_MARGIN = 10.minutes

        fun parseHttpDate(value: String): Instant? =
            try {
                Instant.fromEpochMilliseconds(
                    DateTimeFormatter.RFC_1123_DATE_TIME.parse(value, java.time.Instant::from).toEpochMilli(),
                )
            } catch (_: DateTimeParseException) {
                null
            }
    }
}

/** Signal `{ list_id, kind }` (#87 §6.2) ; un champ manquant donne `kind` vide, traité comme une descente. */
internal fun signalOf(payload: JsonObject): RealtimeEvent.Changed {
    val listId = (payload["list_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val kind = (payload["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    return RealtimeEvent.Changed(listId?.let { runCatching { Uuid.parse(it) }.getOrNull() }, kind)
}
