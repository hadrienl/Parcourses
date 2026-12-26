package fr.parcourses.core.data.moderation

import fr.parcourses.core.data.FakeRemoteGateway
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.SharingRequestError
import fr.parcourses.core.network.dto.ContentReportKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Signaler et bloquer (#173) : appels à la passerelle, messages d'erreur, produits masqués, descente après blocage. */
class ModerationRepositoryTest {
    private val gateway = FakeRemoteGateway()
    private val products = InMemoryReportedProducts()
    private var pulls = 0
    private var online = true
    private val repository =
        ModerationRepository(gateway, products, isOnline = { online }, pull = { pulls++ })

    private val target = "88888888-8888-4888-8888-888888888888"
    private val list = "99999999-9999-4999-8999-999999999999"

    private fun failure(block: suspend () -> Unit): ContentReportErrorKind =
        runBlocking {
            try {
                block()
                fail("échec attendu")
                error("inatteignable")
            } catch (e: ModerationFailure) {
                e.kind
            }
        }

    @Test
    fun aReportGoesToTheEdgeFunctionWithoutPulling() =
        runBlocking {
            val result = repository.reportContent(ContentReportKind.Member, target)
            assertEquals(gateway.reportResult, result)
            assertEquals(listOf("reportContent:member:$target:false"), gateway.callsOf("reportContent"))
            assertEquals(0, pulls)
            assertTrue(products.reportedProductIds.value.isEmpty())
        }

    @Test
    fun aReportedProductIsHiddenOnThisDevice() =
        runBlocking {
            repository.reportContent(ContentReportKind.Product, target)
            assertEquals(setOf(target), repository.reportedProductIds.value)
        }

    @Test
    fun blockingPullsSoLeftListsLeaveTheDevice() =
        runBlocking {
            repository.blockUser(target)
            repository.reportContent(ContentReportKind.List, target, block = true)
            assertEquals(listOf("blockUser:$target"), gateway.callsOf("blockUser"))
            assertEquals(2, pulls)
        }

    @Test
    fun theSenderOfAnInvitationComesFromTheServer() =
        runBlocking {
            assertEquals(gateway.invitationSenderResult.toString(), repository.invitationSender(target))
            assertEquals(listOf("invitationSender:$target"), gateway.callsOf("invitationSender"))
            assertEquals(0, pulls)
        }

    @Test
    fun aFailedPullDoesNotUndoTheBlock() =
        runBlocking {
            val failing =
                ModerationRepository(gateway, products, pull = { throw RemoteError.Network() })
            failing.blockUser(target)
            assertEquals(1, gateway.callsOf("blockUser").size)
        }

    @Test
    fun aListLeftByTheBlockIsForgottenEvenIfThePullFails() =
        runBlocking {
            val steps = mutableListOf<String>()
            val leaving =
                ModerationRepository(
                    gateway,
                    products,
                    pull = {
                        steps += "pull"
                        throw RemoteError.Network()
                    },
                    forgetList = { steps += "forget:$it" },
                )
            leaving.blockUser(target, leaving = "L")
            leaving.reportContent(ContentReportKind.List, target, block = true, leaving = "L")
            leaving.reportContent(ContentReportKind.Member, target, block = false, leaving = "L")
            assertEquals(listOf("forget:L", "pull", "forget:L", "pull"), steps)
        }

    /** Dépôt qui note dans [steps] les listes oubliées et la descente ; [owned] : listes de chaque propriétaire. */
    private fun recording(
        steps: MutableList<String>,
        owned: Map<String, List<String>> = emptyMap(),
    ) = ModerationRepository(
        gateway,
        products,
        pull = { steps += "pull" },
        forgetList = { steps += "forget:$it" },
        listsOwnedBy = { owned[it].orEmpty() },
    )

    @Test
    fun blockingForgetsEveryListOfThatPersonBeforeThePull() =
        runBlocking {
            // Sinon la descente annoncerait chacune « n'est plus partagée avec vous », alors que c'est moi qui pars.
            val steps = mutableListOf<String>()
            val sender = gateway.invitationSenderResult.toString()
            val repository = recording(steps, mapOf(target to listOf("A", "B"), sender to listOf("C")))

            repository.blockUser(target, leaving = "A")
            assertEquals(listOf("forget:A", "forget:B", "pull"), steps)

            steps.clear()
            repository.reportContent(ContentReportKind.Member, target, block = true)
            assertEquals(listOf("forget:A", "forget:B", "pull"), steps)

            steps.clear()
            repository.reportContent(ContentReportKind.List, list, block = true, blockedUser = target, leaving = list)
            assertEquals(listOf("forget:A", "forget:B", "forget:$list", "pull"), steps)

            // Invitation : l'expéditeur est demandé avant, elle disparaît avec le blocage.
            steps.clear()
            repository.reportContent(ContentReportKind.Invitation, target, block = true)
            assertEquals(
                listOf("invitationSender:$target", "reportContent:invitation:$target:true"),
                gateway.calls.takeLast(2),
            )
            assertEquals(listOf("forget:C", "pull"), steps)
        }

    @Test
    fun anUnknownSenderDoesNotStopTheReport() =
        runBlocking {
            val steps = mutableListOf<String>()
            gateway.failNext("invitationSender", RemoteError.Network())

            recording(steps).reportContent(ContentReportKind.Invitation, target, block = true)

            assertEquals(listOf("reportContent:invitation:$target:true"), gateway.callsOf("reportContent"))
            assertEquals(listOf("pull"), steps)
        }

    @Test
    fun aGoneMemberOrListIsPulledAgain() {
        val steps = mutableListOf<String>()
        val repository = recording(steps)
        gateway.failNext("blockUser", SharingRequestError("not_found"))
        assertEquals(ContentReportErrorKind.NotFound, failure { repository.blockUser(target) })
        gateway.failNext("reportContent", SharingRequestError("not_found"))
        assertEquals(
            ContentReportErrorKind.NotFound,
            failure { repository.reportContent(ContentReportKind.List, target) },
        )
        // Une invitation disparue est relue par l'écran, sans descente.
        gateway.failNext("reportContent", SharingRequestError("not_found"))
        assertEquals(
            ContentReportErrorKind.NotFound,
            failure { repository.reportContent(ContentReportKind.Invitation, target) },
        )
        assertEquals(listOf("pull", "pull"), steps)
    }

    @Test
    fun anUnpublishedProductIsHiddenAnyway() {
        gateway.failNext("reportContent", SharingRequestError("not_found"))
        assertEquals(
            ContentReportErrorKind.NotFound,
            failure { repository.reportContent(ContentReportKind.Product, target) },
        )
        assertEquals(setOf(target), repository.reportedProductIds.value)
    }

    @Test
    fun errorsBecomeMessages() {
        gateway.failNext("reportContent", SharingRequestError("report_limit"))
        assertEquals(
            ContentReportErrorKind.ReportLimit,
            failure { repository.reportContent(ContentReportKind.List, target) },
        )

        gateway.failNext("reportContent", SharingRequestError("not_found"))
        assertEquals(
            ContentReportErrorKind.NotFound,
            failure { repository.reportContent(ContentReportKind.List, target) },
        )

        gateway.failNext("blockUser", SharingRequestError("invalid_block"))
        assertEquals(ContentReportErrorKind.Unknown, failure { repository.blockUser(target) })

        gateway.failNext("blockUser", RemoteError.Network())
        assertEquals(ContentReportErrorKind.Offline, failure { repository.blockUser(target) })

        gateway.failNext("reportContent", RemoteError.Server("500"))
        assertEquals(
            ContentReportErrorKind.Unknown,
            failure { repository.reportContent(ContentReportKind.List, target) },
        )
    }

    @Test
    fun offlineNothingIsSentNorQueued() {
        online = false
        assertEquals(
            ContentReportErrorKind.Offline,
            failure { repository.reportContent(ContentReportKind.Product, target) },
        )
        assertTrue(gateway.callsOf("reportContent").isEmpty())
        assertTrue(products.reportedProductIds.value.isEmpty())
    }

    @Test
    fun reportErrorKindFollowsTheContract() {
        assertEquals(ContentReportErrorKind.Offline, ModerationDecisions.reportErrorKind(null))
        assertEquals(ContentReportErrorKind.ReportLimit, ModerationDecisions.reportErrorKind("report_limit"))
        assertEquals(ContentReportErrorKind.NotFound, ModerationDecisions.reportErrorKind("not_found"))
        listOf("invalid_kind", "invalid_block", "rpc_failed", "unauthorized", "daily_limit").forEach {
            assertEquals(it, ContentReportErrorKind.Unknown, ModerationDecisions.reportErrorKind(it))
        }
    }
}
