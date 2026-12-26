package fr.parcourses.feature.lists

import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.database.entity.ProductEntity
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.ListParticipant
import fr.parcourses.core.network.dto.ListSharing
import fr.parcourses.core.network.dto.ReceivedInvitation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.uuid.Uuid

/** Signaler et bloquer (#173) vus des modèles : invitations, feuille « Partager », suggestions du catalogue. */
@RunWith(AndroidJUnit4::class)
class ModerationViewModelsTest : ListsTest() {
    private val sharing = FakeSharingService()
    private val moderation = FakeModerationService()
    private val camille: Uuid = Uuid.parse("44444444-4444-4444-8444-444444444444")

    private fun invitation(inviterId: Uuid? = camille) =
        ReceivedInvitation(
            id = Uuid.parse("55555555-5555-4555-8555-555555555555"),
            listId = sharing.listId,
            listName = "Courses du week-end",
            inviterName = "Camille",
            role = ListRole.Editor,
            expiresAt = sharing.now + FakeSharingService.SEVEN_DAYS,
            inviterId = inviterId,
        )

    private fun invitationsModel() = tracked { InvitationsViewModel(sharing, flowOf(true), moderation = moderation) }

    // region Invitation reçue

    @Test
    fun reportingAnInvitationKeepsItAndThanks() {
        sharing.received = listOf(invitation())
        val model = invitationsModel()
        model.uiState.await { it.invitations.size == 1 }

        model.report(invitation(), block = false)

        val state = model.uiState.await { it.notice != null }
        assertEquals(ModerationOutcome.Reported, state.notice)
        assertEquals(1, state.invitations.size)
        assertEquals(listOf("report:invitation:${invitation().id}:false"), moderation.calls)
    }

    @Test
    fun reportingAndBlockingRemovesTheInvitation() {
        sharing.received = listOf(invitation(inviterId = null))
        val model = invitationsModel()
        model.uiState.await { it.invitations.size == 1 }

        // Sans `inviter_id` (serveur actuel) : « Signaler et bloquer » passe quand même par `report-content`.
        // Le serveur refuse l'invitation avec le blocage : la relecture qui suit ne la rend plus.
        sharing.received = emptyList()
        model.report(invitation(inviterId = null), block = true)

        val state = model.uiState.await { it.notice != null }
        assertEquals(ModerationOutcome.ReportedAndBlocked("Camille"), state.notice)
        assertTrue(state.invitations.isEmpty())
    }

    @Test
    fun blockingResolvesTheSenderFirst() {
        sharing.received = listOf(invitation(inviterId = null))
        val model = invitationsModel()
        model.uiState.await { it.invitations.size == 1 }

        // `my_invitations` ne donne pas l'expéditeur : `invitation_sender`, puis `block_user`.
        // Le serveur refuse l'invitation avec le blocage : la relecture qui suit ne la rend plus.
        sharing.received = emptyList()
        model.block(invitation(inviterId = null))

        val state = model.uiState.await { it.notice != null }
        assertEquals(ModerationOutcome.Blocked("Camille"), state.notice)
        assertEquals(
            listOf("sender:${invitation().id}", "block:${moderation.invitationSender}"),
            moderation.calls,
        )
        assertTrue(state.invitations.isEmpty())
    }

    @Test
    fun blockingUsesAKnownSender() {
        sharing.received = listOf(invitation())
        val model = invitationsModel()
        model.uiState.await { it.invitations.size == 1 }

        model.block(invitation())

        model.uiState.await { it.notice != null }
        assertEquals(listOf("block:$camille"), moderation.calls)
    }

    @Test
    fun aFailedReportShowsWhyAndKeepsTheInvitation() {
        sharing.received = listOf(invitation())
        val model = invitationsModel()
        model.uiState.await { it.invitations.size == 1 }
        moderation.failure = ContentReportErrorKind.ReportLimit

        model.report(invitation(), block = true)

        val state = model.uiState.await { it.notice != null }
        assertEquals(ModerationOutcome.Failed(ContentReportErrorKind.ReportLimit), state.notice)
        assertEquals(1, state.invitations.size)
        assertNull(state.moderating)
        model.noticeShown()
        assertNull(model.uiState.value.notice)
    }

    @Test
    fun anInvitationThatNoLongerExistsLeavesTheCards() {
        sharing.received = listOf(invitation())
        val model = invitationsModel()
        model.uiState.await { it.invitations.size == 1 }
        // Révoquée entre-temps : `not_found`, puis la relecture retire la carte.
        sharing.received = emptyList()
        moderation.failure = ContentReportErrorKind.NotFound

        model.report(invitation(), block = false)

        val state = model.uiState.await { it.notice != null && it.invitations.isEmpty() }
        // Pas de « Réessayez » : réessayer échouerait toujours.
        assertEquals(ModerationOutcome.Gone, state.notice)
    }

    @Test
    fun withoutModerationThereIsNoMenu() {
        assertNull(tracked { InvitationsViewModel(sharing) }.moderationActions)
        assertTrue(invitationsModel().moderationActions != null)
    }

    // endregion

    // region Feuille « Partager »

    /** Je suis membre d'une liste de Camille, avec Léo. */
    private fun memberSheet(onLeft: (AccessChange.Removed) -> Unit = {}): ShareListViewModel {
        val leo = Uuid.parse("66666666-6666-4666-8666-666666666666")
        sharing.sharing =
            ListSharing(
                sharing.listId,
                ListRole.Editor,
                ListParticipant(camille, "Camille"),
                members =
                    listOf(
                        ListParticipant(sharing.me, "Hadrien", ListRole.Editor, isMe = true),
                        ListParticipant(leo, "Léo", ListRole.Viewer),
                    ),
            )
        return tracked {
            ShareListViewModel(
                listId = sharing.listId.toString(),
                service = sharing,
                listName = flowOf("Courses du week-end"),
                moderation = moderation,
                onLeftByBlock = onLeft,
            )
        }
    }

    @Test
    fun blockingTheOwnerLeavesTheListAndTellsMyLists() {
        var removed: AccessChange.Removed? = null
        val model = memberSheet { removed = it }
        val state = model.uiState.await { it.load == ShareLoad.Loaded && it.listName.isNotEmpty() }
        val owner = state.members.first { it.role == ListRole.Owner }

        model.blockMember(owner)

        assertTrue(model.uiState.await { it.left }.left)
        assertEquals(listOf("block:$camille"), moderation.calls)
        assertEquals(sharing.listId.toString(), removed?.listId)
        assertEquals(ModerationOutcome.Blocked("Camille", leftList = "Courses du week-end"), removed?.notice)
        // Retirée de l'appareil avant la descente, même hors ligne juste après.
        assertEquals(listOf(sharing.listId.toString()), moderation.left)
    }

    @Test
    fun blockingAnotherMemberKeepsTheSheetOpen() {
        val model = memberSheet { error("la liste n'est pas quittée") }
        val state = model.uiState.await { it.load == ShareLoad.Loaded }
        val leo = state.members.first { it.displayName == "Léo" }

        model.reportMember(leo, block = true)

        val message = model.uiState.await { it.message != null }.message
        assertEquals(ShareMessage.Moderation(ModerationOutcome.ReportedAndBlocked("Léo")), message)
        assertFalse(model.uiState.value.left)
        assertEquals(listOf("report:member:${leo.userId}:true"), moderation.calls)
        assertTrue(moderation.left.isEmpty())
    }

    @Test
    fun reportingTheListBlocksItsOwnerOnlyWhenAsked() {
        val model = memberSheet()
        model.uiState.await { it.load == ShareLoad.Loaded && it.listName.isNotEmpty() }

        model.reportList(block = false)
        assertEquals(
            ShareMessage.Moderation(ModerationOutcome.Reported),
            model.uiState.await { it.message != null }.message,
        )
        model.messageShown()
        model.uiState.await { it.busyId == null }

        model.reportList(block = true)
        assertTrue(model.uiState.await { it.left }.left)
        assertEquals(
            listOf("report:list:${sharing.listId}:false", "report:list:${sharing.listId}:true"),
            moderation.calls,
        )
        assertEquals(listOf(sharing.listId.toString()), moderation.left)
        // Le propriétaire est passé au dépôt, qui oublie aussi ses autres listes avant la descente.
        assertEquals(listOf<String?>(camille.toString()), moderation.blockedUsers)
    }

    @Test
    fun aMemberWhoLeftMeanwhileIsGone() {
        val model = memberSheet { error("la liste n'est pas quittée") }
        val state = model.uiState.await { it.load == ShareLoad.Loaded }
        moderation.failure = ContentReportErrorKind.NotFound

        model.blockMember(state.members.first { it.displayName == "Léo" })

        assertEquals(
            ShareMessage.Moderation(ModerationOutcome.Gone),
            model.uiState.await { it.message != null }.message,
        )
    }

    @Test
    fun anOfflineBlockSaysSo() {
        val model = memberSheet()
        val state = model.uiState.await { it.load == ShareLoad.Loaded }
        moderation.failure = ContentReportErrorKind.Offline

        model.blockMember(state.members.first { it.displayName == "Léo" })

        assertEquals(
            ShareMessage.Moderation(ModerationOutcome.Failed(ContentReportErrorKind.Offline, block = true)),
            model.uiState.await { it.message != null }.message,
        )
    }

    // endregion

    // region Suggestions du catalogue

    @Test
    fun aReportedProductLeavesTheSuggestions() =
        runBlocking {
            val id = lists.createList("Apéro de samedi", clock).id
            val other = lists.createList("Autre", clock).id
            lists.addItem(other, "yaourt", "yaourt", null, null, "dairy", clock)
            val yakitori = ProductEntity("77777777-7777-4777-8777-777777777777", "yakitori", "yakitori", "world-food")
            db.products().upsertAll(listOf(yakitori))
            val model = detailModel(id, moderation = moderation)
            model.uiState.await { it.isLoaded }
            assertTrue(model.canReportSuggestions)

            model.type("ya")
            val suggestions = model.uiState.await { it.suggestions.size == 2 }.suggestions
            // Seule la suggestion du catalogue peut être signalée, jamais un libellé de l'historique.
            assertEquals(listOf(false, true), suggestions.map { it.isFromCatalog })

            model.reportSuggestion(suggestions[0])
            assertTrue(moderation.calls.isEmpty())
            model.reportSuggestion(suggestions[1])

            val state = model.uiState.await { it.suggestions.size == 1 && it.notice != null }
            assertEquals(listOf("yaourt"), state.suggestions.map { it.normalizedName })
            assertEquals(ModerationOutcome.ProductReported("yakitori"), state.notice)
            assertEquals(listOf("report:product:${yakitori.id}:false"), moderation.calls)
        }

    @Test
    fun aFailedProductReportKeepsTheSuggestion() =
        runBlocking {
            val id = lists.createList("Apéro de samedi", clock).id
            val yakitori = ProductEntity("77777777-7777-4777-8777-777777777777", "yakitori", "yakitori", "world-food")
            db.products().upsertAll(listOf(yakitori))
            val model = detailModel(id, moderation = moderation)
            model.uiState.await { it.isLoaded }
            model.type("yak")
            val suggestion =
                model.uiState
                    .await { it.suggestions.size == 1 }
                    .suggestions
                    .single()
            moderation.failure = ContentReportErrorKind.Offline

            model.reportSuggestion(suggestion)

            // Masquée pendant l'appel, elle revient après le refus.
            val state = model.uiState.await { it.notice != null && it.suggestions.size == 1 }
            assertEquals(ModerationOutcome.Failed(ContentReportErrorKind.Offline), state.notice)

            // Déjà retiré du catalogue (`not_found`) : il ne sera plus proposé, comme après un signalement.
            model.noticeShown()
            moderation.failure = ContentReportErrorKind.NotFound
            model.reportSuggestion(suggestion)
            assertEquals(
                ModerationOutcome.ProductReported("yakitori"),
                model.uiState.await { it.notice != null }.notice,
            )
        }

    @Test
    fun aSuggestionBeingReportedIsHiddenUntilTheServerAnswers() =
        runBlocking {
            val id = lists.createList("Apéro de samedi", clock).id
            val yakitori = ProductEntity("77777777-7777-4777-8777-777777777777", "yakitori", "yakitori", "world-food")
            db.products().upsertAll(listOf(yakitori))
            val model = detailModel(id, moderation = moderation)
            model.uiState.await { it.isLoaded }
            model.type("yak")
            val suggestion =
                model.uiState
                    .await { it.suggestions.size == 1 }
                    .suggestions
                    .single()
            val gate = CompletableDeferred<Unit>()
            moderation.gate = gate
            moderation.failure = ContentReportErrorKind.ReportLimit

            model.reportSuggestion(suggestion)
            // Masquée dès la confirmation : ni ajoutée ni signalée une seconde fois pendant l'appel.
            model.uiState.await { it.suggestions.isEmpty() }
            model.reportSuggestion(suggestion)

            gate.complete(Unit)
            // Refusée : elle revient, avec le message.
            val state = model.uiState.await { it.notice != null && it.suggestions.size == 1 }
            assertEquals(ModerationOutcome.Failed(ContentReportErrorKind.ReportLimit), state.notice)
            assertEquals(listOf("report:product:${yakitori.id}:false"), moderation.calls)
        }

    @Test
    fun withoutModerationSuggestionsCannotBeReported() {
        assertFalse(detailModel("x").canReportSuggestions)
    }

    // endregion
}
