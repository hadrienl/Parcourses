@file:Suppress("ktlint:standard:max-line-length")

package fr.parcourses.core.network

import fr.parcourses.core.network.FakeSupabase.Reply
import fr.parcourses.core.network.dto.CheckUpload
import fr.parcourses.core.network.dto.EmailCodePurpose
import fr.parcourses.core.network.dto.GraphSnapshotResponse
import fr.parcourses.core.network.dto.ListItemFields
import fr.parcourses.core.network.dto.ListItemUpsert
import fr.parcourses.core.network.dto.ListUpsert
import fr.parcourses.core.network.dto.ProductResolutionRequest
import fr.parcourses.core.network.dto.RemoteUnpublishedProduct
import fr.parcourses.core.network.dto.VisitAccess
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Le gateway contre un faux serveur HTTP : ce qui part sur le fil, et ce que l'app en retient. */
class SupabaseGatewayTest {
    private val harness = GatewayHarness()
    private val server = harness.server
    private val gateway = harness.gateway
    private val id = Uuid.parse("11111111-1111-4111-8111-111111111111")
    private val now = Instant.parse("2026-11-08T10:00:00Z")

    @After
    fun tearDown() = harness.close()

    private suspend inline fun <reified E : RemoteError> expectError(block: () -> Unit): E {
        try {
            block()
        } catch (e: RemoteError) {
            assertTrue("attendu ${E::class.simpleName}, reçu $e", e is E)
            return e as E
        }
        fail("aucune erreur levée")
        error("unreachable")
    }

    private fun json(text: String) =
        kotlinx.serialization.json.Json
            .parseToJsonElement(text)

    // region Photos des recettes (#182)

    @Test
    fun aRecipePhotoIsReadWithTheUserToken() =
        runBlocking<Unit> {
            val me = gateway.ensureSession()
            server.files["menu-images/aa/abc/thumb.webp"] = byteArrayOf(1, 2, 3)
            assertEquals(listOf<Byte>(1, 2, 3), gateway.menuImageData("aa/abc/thumb.webp", me).toList())
            val request = server.requests.last()
            assertEquals("/storage/v1/object/authenticated/menu-images/aa/abc/thumb.webp", request.url.encodedPath)
            assertEquals(listOf("publishable-key"), request.headers.getAll("apikey"))
            assertTrue(
                request.headers
                    .getAll("Authorization")!!
                    .single()
                    .startsWith("Bearer ey"),
            )
        }

    @Test
    fun anUnreadableRecipePhotoIsForbiddenAndAnOutageIsNot() =
        runBlocking<Unit> {
            val me = gateway.ensureSession()
            for (status in listOf(HttpStatusCode.BadRequest, HttpStatusCode.Forbidden, HttpStatusCode.NotFound)) {
                server.filesStatus = status
                expectError<RemoteError.Forbidden> { gateway.menuImageData("aa/abc/thumb.webp", me) }
            }
            server.filesStatus = HttpStatusCode.InternalServerError
            expectError<RemoteError.Server> { gateway.menuImageData("aa/abc/thumb.webp", me) }
        }

    @Test
    fun aRecipePhotoIsNeverAskedForAnotherAccount() =
        runBlocking<Unit> {
            gateway.ensureSession()
            val before = server.requests.size
            expectError<RemoteError.AccountChanged> { gateway.menuImageData("aa/abc/thumb.webp", Uuid.random()) }
            assertEquals(before, server.requests.size)
        }

    // endregion

    // region Session

    @Test
    fun ensureSessionCreatesOneAnonymousAccountEvenWhenCalledConcurrently() =
        runBlocking<Unit> {
            val ids = (1..4).map { async { gateway.ensureSession() } }.awaitAll()
            assertEquals(1, server.signUps)
            assertEquals(setOf(Uuid.parse(server.userId)), ids.toSet())
            val signUp = server.requests.first { it.url.encodedPath.endsWith("/signup") }
            assertEquals("publishable-key", signUp.headers["apikey"])
            assertEquals(server.userId, harness.store.read().lastAccountId)
            assertNotNull(harness.store.read().session)
        }

    @Test
    fun theSessionSurvivesARestart() =
        runBlocking<Unit> {
            gateway.ensureSession()
            val restarted = GatewayHarness(FakeSupabase(), harness.store)
            try {
                assertEquals(Uuid.parse(server.userId), restarted.gateway.ensureSession())
                assertEquals(0, restarted.server.signUps)
            } finally {
                restarted.close()
            }
        }

    @Test
    fun withoutSessionARequestCreatesNoAccountAndSendsNothing() =
        runBlocking<Unit> {
            expectError<RemoteError.Unauthorized> { gateway.fetchLists(null) }
            expectError<RemoteError.Unauthorized> { gateway.saveList(ListUpsert(id, "Sans session")) }
            expectError<RemoteError.Unauthorized> { gateway.currentAccountId() }
            expectError<RemoteError.Unauthorized> { gateway.sessionAccountId() }
            assertEquals(0, server.signUps)
            assertTrue(server.restRequests().isEmpty())
        }

    @Test
    fun aSessionOfAnotherAccountIsReportedNotUsed() =
        runBlocking<Unit> {
            gateway.ensureSession()
            harness.store.update { it.copy(lastAccountId = "bbbbbbbb-0000-4000-8000-000000000002") }
            expectError<RemoteError.AccountChanged> { gateway.fetchLists(null) }
            expectError<RemoteError.AccountChanged> { gateway.ensureSession() }
            // Le compte réel reste lisible pour réidentifier les données locales.
            val actual = gateway.sessionAccountId()
            gateway.acknowledgeAccount(actual)
            assertEquals(emptyList<Any>(), gateway.fetchLists(null))
        }

    @Test
    fun requestsCarryTheApiKeyAndTheUserToken() =
        runBlocking<Unit> {
            gateway.ensureSession()
            gateway.fetchCategories()
            val request = server.restRequests().single()
            assertEquals("publishable-key", request.headers["apikey"])
            assertTrue(request.headers["Authorization"]!!.startsWith("Bearer ey"))
        }

    @Test
    fun serverDateComesFromTheHttpHeader() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply("GET categories", Reply(headers = mapOf("Date" to "Sun, 08 Nov 2026 10:00:00 GMT")))
            assertEquals(now, gateway.serverDate())
        }

    // endregion

    // region Suppression du compte (#68)

    @Test
    fun deletingTheAccountRefreshesTheSessionThenCallsTheRpcWithAnEmptyBody() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply("POST rpc/delete_my_account", Reply(HttpStatusCode.NoContent, ""))

            gateway.deleteAccount()

            assertEquals(1, server.refreshes)
            val rpc = server.restRequests().single()
            assertEquals("/rest/v1/rpc/delete_my_account", rpc.url.encodedPath)
            assertEquals(json("{}"), json(server.bodyOf(rpc)))
            // Rafraîchie avant l'appel : la requête part avec le jeton neuf.
            val refresh = server.requests.indexOfFirst { it.url.encodedPath.endsWith("/auth/v1/token") }
            assertTrue(refresh < server.requests.indexOf(rpc))
            assertEquals(1, server.signUps)
        }

    @Test
    fun deletingWithoutSessionCreatesNoAccountAndSendsNothing() =
        runBlocking<Unit> {
            expectError<RemoteError.Unauthorized> { gateway.deleteAccount() }
            assertEquals(0, server.signUps)
            assertTrue(server.requests.isEmpty())
        }

    @Test
    fun theDeletionTargetsTheSessionAccountEvenWhenItDiffersFromTheLastKnown() =
        runBlocking<Unit> {
            gateway.ensureSession()
            harness.store.update { it.copy(lastAccountId = "bbbbbbbb-0000-4000-8000-000000000002") }
            server.reply("POST rpc/delete_my_account", Reply(HttpStatusCode.NoContent, ""))

            gateway.deleteAccount()

            assertEquals(1, server.restRequests().size)
        }

    @Test
    fun temporaryRpcErrorsStayRetryableAndADeletedAccountIsUnauthorized() =
        runBlocking<Unit> {
            gateway.ensureSession()
            // Verrou du calcul du graphe, puis délai de requête : temporaires (contrat 68.1).
            for (code in listOf("55P03", "57014")) {
                server.rest.clear()
                server.reply(
                    "POST rpc/delete_my_account",
                    Reply(HttpStatusCode.InternalServerError, """{"code":"$code","message":"temp"}"""),
                )
                assertEquals(code, expectError<RemoteError.Server> { gateway.deleteAccount() }.code)
            }
            // Réponse perdue : le compte n'existe plus, le serveur le dit des deux façons, code GoTrue compris.
            server.accountGone = true
            assertEquals("user_not_found", expectError<RemoteError.Unauthorized> { gateway.verifySession() }.authCode)
            val refreshes = server.refreshes
            val refused = expectError<RemoteError.Unauthorized> { gateway.verifySession(refresh = true) }
            assertEquals("refresh_token_not_found", refused.authCode)
            assertEquals(refreshes + 1, server.refreshes)
            assertEquals(
                "refresh_token_not_found",
                expectError<RemoteError.Unauthorized> { gateway.deleteAccount() }.authCode,
            )
            assertEquals(1, server.signUps)
        }

    @Test
    fun verifyingWithARefreshTargetsTheSessionAccountAndWithoutSessionSaysSo() =
        runBlocking<Unit> {
            val none = expectError<RemoteError.Unauthorized> { gateway.verifySession(refresh = true) }
            assertTrue(none.noLocalSession)
            assertNull(none.authCode)
            assertTrue(server.requests.isEmpty())

            gateway.ensureSession()
            harness.store.update { it.copy(lastAccountId = "bbbbbbbb-0000-4000-8000-000000000002") }
            // Sans garde du dernier compte : le compte de la session existe, la vérification passe.
            gateway.verifySession(refresh = true)
            assertEquals(1, server.refreshes)
        }

    @Test
    fun signingOutLocallyEmptiesTheStorageWithoutCallingTheServer() =
        runBlocking<Unit> {
            gateway.ensureSession()
            val before = server.requests.size

            gateway.signOutLocally()

            assertEquals(before, server.requests.size)
            assertEquals(0, server.logouts)
            assertNull(harness.store.read().session)
            assertNull(harness.store.read().lastAccountId)
            expectError<RemoteError.Unauthorized> { gateway.sessionAccountId() }
            // Sans dernier compte connu, le nouveau compte est adopté sans être signalé comme un changement.
            server.userId = "cccccccc-0000-4000-8000-000000000003"
            assertEquals(Uuid.parse(server.userId), gateway.ensureSession())
            assertEquals(Uuid.parse(server.userId), gateway.currentAccountId())
        }

    // endregion

    // region Écritures

    @Test
    fun savingAListUpdatesThenInsertsOnlyWhenMissing() =
        runBlocking<Unit> {
            gateway.ensureSession()
            // Absente : mise à jour vide, puis insertion « on conflict do nothing ».
            gateway.saveList(ListUpsert(id, "Courses"))
            val (patch, post) = server.restRequests()
            assertEquals("PATCH", patch.method.value)
            assertEquals("eq.$id", patch.url.parameters["id"])
            assertEquals("""{"name":"Courses"}""", server.bodyOf(patch))
            assertEquals("POST", post.method.value)
            assertEquals("id", post.url.parameters["on_conflict"])
            assertTrue(post.headers["Prefer"]!!.contains("resolution=ignore-duplicates"))
            assertEquals("""[{"id":"$id","name":"Courses"}]""", server.bodyOf(post))

            // Existante : une mise à jour suffit.
            server.requests.clear()
            server.reply("PATCH lists", Reply(body = """[{"id":"$id"}]"""))
            gateway.saveList(ListUpsert(id, "Renommée"))
            assertEquals(listOf("PATCH"), server.restRequests().map { it.method.value })
        }

    @Test
    fun checksAreSentInOneIdempotentBatchWithExplicitNulls() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply("GET categories", Reply(body = """[{"id":4,"slug":"dairy","name":"C","default_rank":70}]"""))
            val product = Uuid.parse("22222222-2222-4222-8222-222222222222")
            gateway.insertChecks(
                listOf(
                    CheckUpload(id, id, CheckUpload.Target.Category("dairy"), now),
                    CheckUpload(product, id, CheckUpload.Target.Product(product), now),
                ),
            )
            val post = server.restRequests().last()
            assertEquals("checks", post.url.encodedPath.substringAfterLast('/'))
            assertTrue(post.headers["Prefer"]!!.contains("resolution=ignore-duplicates"))
            val rows = json(server.bodyOf(post)).jsonArray
            assertEquals(2, rows.size)
            val first = rows[0].jsonObject
            assertEquals("4", first["category_id"]!!.jsonPrimitive.content)
            assertEquals("null", first["product_id"]!!.jsonPrimitive.content)
            assertEquals("null", rows[1].jsonObject["category_id"]!!.jsonPrimitive.content)
            assertEquals(rows[0].jsonObject.keys, rows[1].jsonObject.keys)
        }

    @Test
    fun anUnknownCategoryIsNeverDroppedAndIsReloadedAtMostOnce() =
        runBlocking<Unit> {
            gateway.ensureSession()
            val check = CheckUpload(id, id, CheckUpload.Target.Category("nouveau"), now)
            expectError<RemoteError.UnknownCategory> { gateway.insertChecks(listOf(check)) }
            val loads = server.restRequests().count { it.url.encodedPath.endsWith("/categories") }
            expectError<RemoteError.UnknownCategory> { gateway.insertChecks(listOf(check)) }
            assertEquals(loads, server.restRequests().count { it.url.encodedPath.endsWith("/categories") })
            assertTrue(server.restRequests().none { it.method.value == "POST" })
        }

    @Test
    fun closingAVisitOnlyTouchesAnOpenOne() =
        runBlocking<Unit> {
            gateway.ensureSession()
            gateway.closeVisit(id, now)
            val patch = server.restRequests().single()
            assertEquals("PATCH", patch.method.value)
            assertEquals("is.null", patch.url.parameters["ended_at"])
            assertEquals("eq.$id", patch.url.parameters["id"])
            assertEquals("""{"ended_at":"2026-11-08T10:00:00Z"}""", server.bodyOf(patch))
        }

    @Test
    fun visitAccessTellsOpenClosedAndInvisible() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply(
                "GET visits",
                Reply(body = """[{"ended_at":null}]"""),
                Reply(body = """[{"ended_at":"2026-11-08T10:00:00+00:00"}]"""),
                Reply(),
            )
            assertEquals(VisitAccess.Open, gateway.visitAccess(id))
            assertEquals(VisitAccess.Closed, gateway.visitAccess(id))
            assertEquals(VisitAccess.NotVisible, gateway.visitAccess(id))
        }

    // endregion

    // region Lecture et RPC

    @Test
    fun fetchesAreSelectiveAndPaged() =
        runBlocking<Unit> {
            gateway.ensureSession()
            val row = """{"id":"$id","owner_id":"$id","name":"C","created_at":"2026-11-08T10:00:00+00:00","updated_at":"2026-11-08T10:00:00+00:00"}"""
            server.reply("GET lists", Reply(body = "[$row]"), Reply(body = "[]"))
            val lists = gateway.fetchLists(now)
            assertEquals(1, lists.size)
            val gets = server.restRequests()
            assertEquals(2, gets.size)
            assertEquals(
                "id,name,owner_id,created_at,updated_at,updated_by".split(",").toSet(),
                gets[0]
                    .url.parameters["select"]!!
                    .split(",")
                    .toSet(),
            )
            // Curseur avec recouvrement de 5 s.
            assertEquals("gte.2026-11-08T09:59:55Z", gets[0].url.parameters["updated_at"])
            // `id` départage les lignes de même date.
            val order = gets[0].url.parameters["order"].orEmpty()
            assertTrue(order, order.startsWith("updated_at.asc") && order.contains(",id.asc"))
        }

    @Test
    fun rpcCallsUseTheServerParameterNames() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply(
                "POST rpc/nearby_stores",
                Reply(
                    body = """[{"id":"$id","name":"S","chain":null,"address":null,"distance_m":12.5,"organic_aisle":true}]""",
                ),
            )
            val stores = gateway.nearbyStores(43.6, 0.58, 3000, 5)
            assertEquals(12.5, stores.single().distanceM, 0.0)
            val nearby = json(server.bodyOf(server.restRequests().last())).jsonObject
            assertEquals(setOf("lat", "lng", "radius_m", "max_results"), nearby.keys)

            server.reply("POST rpc/search_stores", Reply(body = "[]"))
            gateway.searchStores("Lidl", 20)
            assertEquals(setOf("q", "max_results"), json(server.bodyOf(server.restRequests().last())).jsonObject.keys)

            server.reply(
                "POST rpc/resolve_products",
                Reply(body = """[{"normalized_name":"lait","id":null,"name":null,"category_slug":null}]"""),
            )
            val resolved = gateway.resolveProducts(listOf(ProductResolutionRequest("Lait", "dairy")))
            assertNull(resolved.single().id)
            val items = json(server.bodyOf(server.restRequests().last())).jsonObject["p_items"] as JsonArray
            assertEquals("dairy", (items.single() as JsonObject)["category_slug"]!!.jsonPrimitive.content)

            server.reply(
                "POST rpc/store_graph_snapshot",
                Reply(body = "null"),
                Reply(body = """{"none":true}"""),
                Reply(body = """{"snapshot_version":3}"""),
            )
            assertEquals(GraphSnapshotResponse.Unchanged, gateway.graphSnapshot(id, 3))
            assertEquals(GraphSnapshotResponse.None, gateway.graphSnapshot(id, null))
            assertEquals(GraphSnapshotResponse.Payload("""{"snapshot_version":3}"""), gateway.graphSnapshot(id, null))
            val snapshot = json(server.bodyOf(server.restRequests().last())).jsonObject
            assertEquals(setOf("p_store_id", "p_known_version"), snapshot.keys)
            assertEquals("null", snapshot["p_known_version"]!!.jsonPrimitive.content)
        }

    @Test
    fun resolvingNothingSendsNothing() =
        runBlocking<Unit> {
            assertEquals(emptyList<Any>(), gateway.resolveProducts(emptyList()))
            assertTrue(server.requests.isEmpty())
        }

    // endregion

    // region Erreurs

    @Test
    fun serverErrorsAreClassified() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply("PATCH visits", Reply(HttpStatusCode.Forbidden, """{"code":"42501","message":"rls"}"""))
            expectError<RemoteError.Forbidden> { gateway.closeVisit(id, now) }

            server.rest.clear()
            server.reply("PATCH visits", Reply(HttpStatusCode.Forbidden, """{"message":"waf"}"""))
            assertEquals("403", expectError<RemoteError.Server> { gateway.closeVisit(id, now) }.code)

            server.rest.clear()
            server.reply("PATCH visits", Reply(HttpStatusCode.BadGateway, "<html>bad gateway</html>"))
            assertEquals("502", expectError<RemoteError.Server> { gateway.closeVisit(id, now) }.code)

            server.rest.clear()
            server.reply(
                "POST rpc/resolve_products",
                Reply(HttpStatusCode.NotFound, """{"code":"PGRST202","message":"no function"}"""),
            )
            assertEquals(
                "PGRST202",
                expectError<RemoteError.Rejected> {
                    gateway.resolveProducts(listOf(ProductResolutionRequest("a", null)))
                }.code,
            )

            server.rest.clear()
            server.reply("POST visits", Reply(HttpStatusCode.Conflict, """{"code":"23503","message":"fk"}"""))
            expectError<RemoteError.DependencyMissing> {
                gateway.createVisit(
                    fr.parcourses.core.network.dto
                        .VisitInsert(id, id, null, false, now),
                )
            }
        }

    @Test
    fun aNetworkFailureIsClassifiedAsNetwork() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.failWith = IOException("unreachable")
            assertFalse(expectError<RemoteError.Network> { gateway.fetchCategories() }.notSent)
        }

    /** #68, C4 : seule une requête jamais partie (marquée par `NotSentInterceptor`) est un « hors ligne » sûr. */
    @Test
    fun aRequestThatNeverLeftTheDeviceIsToldApart() =
        runBlocking<Unit> {
            gateway.ensureSession()
            for (cause in listOf(UnknownHostException("h"), ConnectException("refused"), NoRouteToHostException("r"))) {
                // supabase-kt ne garde que le message : c'est ce que l'intercepteur produit qui doit suffire.
                server.failWith = markIfNotSent(cause)
                assertTrue(
                    cause.javaClass.simpleName,
                    expectError<RemoteError.Network> { gateway.deleteAccount() }.notSent,
                )
            }
            for (cause in listOf(SocketTimeoutException("t"), IOException("connection reset"))) {
                server.failWith = markIfNotSent(cause)
                assertFalse(
                    cause.javaClass.simpleName,
                    expectError<RemoteError.Network> { gateway.deleteAccount() }.notSent,
                )
            }
        }

    @Test
    fun aReplacedSessionFileIsReportedAsAnAccountChange() =
        runBlocking<Unit> {
            gateway.ensureSession()
            // Clé perdue : la session disparaît mais le dernier compte connu reste.
            harness.store.update { it.copy(session = null) }
            val restarted =
                GatewayHarness(FakeSupabase().apply { userId = "bbbbbbbb-0000-4000-8000-000000000002" }, harness.store)
            try {
                expectError<RemoteError.AccountChanged> { restarted.gateway.ensureSession() }
            } finally {
                restarted.close()
            }
        }

    @Test
    fun anUnavailableSecureStorageCreatesNoSecondAccount() =
        runBlocking<Unit> {
            val locked =
                object : fr.parcourses.core.network.session.SecureStateStore {
                    override suspend fun read(): fr.parcourses.core.network.session.SecureState =
                        throw fr.parcourses.core.network.session
                            .SecureStorageUnavailableException("locked")

                    override suspend fun update(
                        transform: (
                            fr.parcourses.core.network.session.SecureState,
                        ) -> fr.parcourses.core.network.session.SecureState,
                    ) = throw fr.parcourses.core.network.session
                        .SecureStorageUnavailableException("locked")
                }
            val other = GatewayHarness(FakeSupabase(), locked)
            try {
                expectError<RemoteError.SecureStorageLocked> { other.gateway.ensureSession() }
                expectError<RemoteError.SecureStorageLocked> { other.gateway.sessionAccountId() }
                assertEquals(0, other.server.signUps)
            } finally {
                other.close()
            }
        }

    @Test
    fun noAccountIsCreatedWhenItsSessionCouldNotBeSaved() =
        runBlocking<Unit> {
            // Premier lancement : le fichier vide se lit sans la clé, mais la session ne pourrait pas s'écrire.
            val unwritable =
                object : fr.parcourses.core.network.session.SecureStateStore by MemorySecureStateStore() {
                    override suspend fun checkWritable() =
                        throw fr.parcourses.core.network.session
                            .SecureStorageUnavailableException("key")

                    override suspend fun update(
                        transform: (
                            fr.parcourses.core.network.session.SecureState,
                        ) -> fr.parcourses.core.network.session.SecureState,
                    ) = throw fr.parcourses.core.network.session
                        .SecureStorageUnavailableException("key")
                }
            val app = GatewayHarness(FakeSupabase(), unwritable)
            try {
                expectError<RemoteError.SecureStorageLocked> { app.gateway.ensureSession() }
                // Sinon le compte existerait sur le serveur sans session sur l'appareil : orphelin.
                assertEquals(0, app.server.signUps)
            } finally {
                app.close()
            }
        }

    // endregion

    // region Comptes e-mail et synchro multi-appareil (#87, lot 87.5)

    @Test
    fun anItemUpdateSendsOnlyItsFieldsAndTellsWhetherARowWasTouched() =
        runBlocking<Unit> {
            gateway.ensureSession()
            val values = ListItemUpsert(id, id, null, "Lait", "2", null)
            server.reply("PATCH list_items", Reply(body = "[]"), Reply(body = """[{"id":"$id"}]"""))

            assertFalse(gateway.updateItem(id, ListItemFields(values, listOf(ListItemFields.CHECKED_AT))))
            assertTrue(gateway.updateItem(id, ListItemFields(values, listOf(ListItemFields.CHECKED_AT))))

            val patch = server.restRequests().first { it.method.value == "PATCH" }
            assertEquals("""{"checked_at":null}""", server.bodyOf(patch))
            assertEquals("eq.$id", patch.url.parameters["id"])
            // Aucune insertion de repli (#87 §6.4).
            assertTrue(server.restRequests().none { it.method.value == "POST" })
        }

    @Test
    fun anItemDeletionTellsWhetherARowWasDeleted() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply("DELETE list_items", Reply(body = """[{"id":"$id"}]"""), Reply(body = "[]"))
            assertTrue(gateway.deleteItem(id))
            assertFalse(gateway.deleteItem(id))
        }

    @Test
    fun listsAndTombstonesAreReadForTheDescent() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply("POST rpc/accessible_list_ids", Reply(body = """[{"id":"$id"}]"""))
            val tomb = """{"id":"$id","list_id":"$id","deleted_at":"2026-11-08T10:00:00+00:00"}"""
            server.reply("GET list_item_tombstones", Reply(body = "[$tomb]"), Reply(body = "[]"))

            assertEquals(listOf(id), gateway.accessibleListIds())
            assertEquals(listOf(id), gateway.fetchTombstones(listOf(id)).map { it.id })
            assertTrue(gateway.fetchTombstones(emptyList()).isEmpty())
            val byIds = server.restRequests().last { it.url.encodedPath.endsWith("list_item_tombstones") }
            assertEquals("in.($id)", byIds.url.parameters["id"])
            gateway.fetchTombstones(after = now)
            val since = server.restRequests().last { it.url.encodedPath.endsWith("list_item_tombstones") }
            assertEquals("gte.2026-11-08T09:59:55Z", since.url.parameters["deleted_at"])
        }

    /** #138 : dépublications lues avec le recouvrement d'une heure du catalogue, paginées dans l'ordre du curseur. */
    @Test
    fun unpublishedProductsAreReadWithTheCatalogOverlap() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply(
                "POST rpc/unpublished_products",
                Reply(body = """[{"id":"$id","unpublished_at":"2026-11-08T10:00:00+00:00"}]"""),
                Reply(body = "[]"),
            )

            assertEquals(listOf(RemoteUnpublishedProduct(id, now)), gateway.fetchUnpublishedProducts(since = now))
            val pages = server.restRequests().filter { it.url.encodedPath.endsWith("rpc/unpublished_products") }
            assertEquals(listOf("0", "1"), pages.map { it.url.parameters["offset"] })
            val first = pages.first()
            val order = first.url.parameters["order"].orEmpty()
            assertTrue(order, order.startsWith("unpublished_at.asc") && order.contains(",id.asc"))
            val body = json(server.bodyOf(first)).jsonObject
            assertEquals(setOf("p_since"), body.keys)
            assertEquals("2026-11-08T09:00:00Z", body["p_since"]!!.jsonPrimitive.content)

            // Sans curseur : toutes les dépublications.
            assertTrue(gateway.fetchUnpublishedProducts(since = null).isEmpty())
            val all = server.restRequests().last { it.url.encodedPath.endsWith("rpc/unpublished_products") }
            assertEquals(JsonNull, json(server.bodyOf(all)).jsonObject["p_since"])
        }

    @Test
    fun aTakenAddressIsReportedThenTheCodeOpensTheExistingAccount() =
        runBlocking<Unit> {
            val anonymous = gateway.ensureSession()
            server.authRefusals["user"] = HttpStatusCode.UnprocessableEntity to "email_exists"
            val taken = expectError<AuthRequestError> { gateway.linkEmail("lea@exemple.fr") }
            assertEquals(422, taken.status)
            assertEquals("email_exists", taken.code)

            gateway.signInWithEmail("lea@exemple.fr")
            val otp = server.requests.last { it.url.encodedPath.endsWith("/auth/v1/otp") }
            val body = json(server.bodyOf(otp)).jsonObject
            assertEquals("false", body["create_user"]?.jsonPrimitive?.content)

            val existing = "bbbbbbbb-0000-4000-8000-000000000002"
            server.verifiedUserId = existing
            server.email = "lea@exemple.fr"
            val verified = gateway.verifyCode("lea@exemple.fr", "123456", EmailCodePurpose.SignIn)
            assertEquals(Uuid.parse(existing), verified.accountId)
            // Le jeton de l'anonyme quitté est gardé avant la vérification.
            val token = checkNotNull(verified.previousAnonymousToken)
            val verify = server.requests.last { it.url.encodedPath.endsWith("/auth/v1/verify") }
            assertEquals("email", json(server.bodyOf(verify)).jsonObject["type"]?.jsonPrimitive?.content)
            // Le dernier compte connu est l'anonyme : la synchronisation reprendra les données.
            expectError<RemoteError.AccountChanged> { gateway.currentAccountId() }
            assertEquals("lea@exemple.fr", gateway.accountEmail())

            gateway.deleteAccount(token)
            val rpc = server.requests.last { it.url.encodedPath.endsWith("rpc/delete_my_account") }
            assertEquals("Bearer $token", rpc.headers[HttpHeaders.Authorization])
            assertNotEquals(anonymous.toString(), existing)
        }

    @Test
    fun aRefusedCodeOrRequestIsClassified() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.authRefusals["otp"] = HttpStatusCode.TooManyRequests to "over_email_send_rate_limit"
            assertEquals(429, expectError<AuthRequestError> { gateway.signInWithEmail("lea@exemple.fr") }.status)
            server.authRefusals["verify"] = HttpStatusCode.Forbidden to "otp_expired"
            val error =
                expectError<AuthRequestError> {
                    gateway.verifyCode("lea@exemple.fr", "000000", EmailCodePurpose.Link)
                }
            assertEquals("otp_expired", error.code)
            // La session anonyme reste.
            assertNotNull(harness.store.read().session)
            val verify = server.requests.last { it.url.encodedPath.endsWith("/auth/v1/verify") }
            assertEquals("email_change", json(server.bodyOf(verify)).jsonObject["type"]?.jsonPrimitive?.content)
        }

    @Test
    fun theDisplayNameIsUpdatedOrInsertedAndSigningOutClearsTheSession() =
        runBlocking<Unit> {
            gateway.ensureSession()
            server.reply("PATCH profiles", Reply(body = "[]"))
            server.reply("GET profiles", Reply(body = """[{"display_name":"Léa"}]"""))
            gateway.setDisplayName("Léa")
            val insert = server.restRequests().last()
            assertEquals("POST", insert.method.value)
            assertEquals("""[{"display_name":"Léa"}]""", server.bodyOf(insert))
            assertEquals("Léa", gateway.displayName())

            gateway.signOut()
            assertEquals(1, server.logouts)
            assertNull(harness.store.read().session)
            assertNull(harness.store.read().lastAccountId)
            expectError<RemoteError.Unauthorized> { gateway.currentAccountId() }
        }

    // endregion

    /** Suites de la relecture (#87) : le rafraîchissement du jeton anonyme est fait au mieux. */
    @Test
    fun aFailedRefreshOfTheAnonymousTokenNeverFailsAValidCode() =
        runBlocking<Unit> {
            // Horloge à 55 min : le jeton expire dans moins de 10 min, il faut le rafraîchir avant de le garder.
            val later =
                object : kotlin.time.Clock {
                    override fun now() =
                        kotlin.time.Clock.System
                            .now() + kotlin.time.Duration.parse("55m")
                }
            val local = GatewayHarness(clock = later)
            try {
                local.gateway.ensureSession()
                local.server.failRefresh = true
                local.server.verifiedUserId = "bbbbbbbb-0000-4000-8000-000000000002"
                local.server.email = "lea@exemple.fr"
                val verified = local.gateway.verifyCode("lea@exemple.fr", "123456", EmailCodePurpose.SignIn)
                assertEquals(Uuid.parse("bbbbbbbb-0000-4000-8000-000000000002"), verified.accountId)
                assertNull(verified.previousAnonymousToken)
            } finally {
                local.close()
            }
        }

    /**
     * Bloquant de la relecture de #95 : session B stockée, proche de l'échéance, jamais chargée en mémoire (app
     * relancée). Elle est lue dans le stockage, sans être importée ni rafraîchie : ni requête, ni session en mémoire.
     */
    @Test
    fun aStoredSessionNearItsExpiryIsReadWithoutLoadingNorRefreshingIt() =
        runBlocking<Unit> {
            // Premier lancement : une session e-mail est enregistrée.
            server.email = "tom@exemple.fr"
            server.verifiedUserId = "bbbbbbbb-0000-4000-8000-000000000002"
            gateway.ensureSession()
            gateway.verifyCode("tom@exemple.fr", "123456", EmailCodePurpose.SignIn)
            // Relance 55 min plus tard (plus de 80 % de la durée de vie) : nouveau client, même stockage.
            val later =
                object : kotlin.time.Clock {
                    override fun now() =
                        kotlin.time.Clock.System
                            .now() + kotlin.time.Duration.parse("55m")
                }
            val relaunched = GatewayHarness(server = server, store = harness.store, clock = later)
            try {
                val before = server.requests.size
                val stored = relaunched.gateway.storedSessionAccount()
                assertEquals(Uuid.parse("bbbbbbbb-0000-4000-8000-000000000002"), stored?.accountId)
                assertEquals("tom@exemple.fr", stored?.email)
                assertEquals(before, server.requests.size)
            } finally {
                relaunched.close()
            }
            assertNull(GatewayHarness().gateway.storedSessionAccount())
        }
}
