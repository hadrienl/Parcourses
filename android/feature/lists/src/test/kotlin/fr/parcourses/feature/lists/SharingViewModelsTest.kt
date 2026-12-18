package fr.parcourses.feature.lists

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sharing.InvitationCardState
import fr.parcourses.core.data.sharing.InviteErrorKind
import fr.parcourses.core.database.entity.ListParticipantEntity
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.InvitationAcceptance
import fr.parcourses.core.network.dto.InvitationPreview
import fr.parcourses.core.network.dto.ReceivedInvitation
import fr.parcourses.core.network.dto.SentInvitation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

/** Modèles du partage (#87, lot 87.6) : feuille « Partager », invitations, partage vu de l'écran Liste. */
@RunWith(AndroidJUnit4::class)
class SharingViewModelsTest : ListsTest() {
    private val service = FakeSharingService()

    private fun shareModel(reloads: MutableSharedFlow<Set<String>> = MutableSharedFlow()) =
        tracked {
            ShareListViewModel(
                listId = service.listId.toString(),
                service = service,
                listName = flowOf("Courses de la semaine"),
                reloads = reloads,
            )
        }

    // region Feuille « Partager »

    @Test
    fun theSheetLoadsMembersAndPendingInvitations() {
        val model = shareModel()
        val state = model.uiState.await { it.load == ShareLoad.Loaded }
        assertTrue(state.isOwner)
        assertEquals(listOf("Hadrien", "Léa"), state.members.map { it.displayName })
        assertEquals(listOf("c.martin@exemple.fr"), state.invitations.map { it.email })
        assertEquals("Courses de la semaine", state.listName)
        assertEquals(ListRole.Editor, state.role)
    }

    @Test
    fun beforeListSharingAnswersTheSheetFollowsTheLocalRole() {
        service.failure = InviteErrorKind.Offline
        val model =
            tracked {
                ShareListViewModel(
                    listId = service.listId.toString(),
                    service = service,
                    localRole = flowOf(ListRole.Editor),
                )
            }
        // Hors ligne, `list_sharing` illisible : un membre voit « Membres », pas le formulaire d'invitation.
        val state = model.uiState.await { it.load == ShareLoad.Offline && it.localRole != null }
        assertFalse(state.showsOwnerSheet)

        val owner =
            tracked {
                ShareListViewModel(service.listId.toString(), service, localRole = flowOf(ListRole.Owner))
            }
        assertTrue(owner.uiState.await { it.localRole != null }.showsOwnerSheet)
    }

    @Test
    fun anInvalidAddressNeverLeavesTheDevice() {
        val model = shareModel()
        model.uiState.await { it.load == ShareLoad.Loaded }
        model.email.setTextAndPlaceCursorAtEnd("lea@exemple")
        model.send()
        assertEquals(InviteErrorKind.InvalidEmail, model.uiState.value.emailError)
        assertTrue(service.calls.none { it.startsWith("send") })
    }

    @Test
    fun sendingInvitesWithTheChosenRoleAndClearsTheField() {
        val model = shareModel()
        model.uiState.await { it.load == ShareLoad.Loaded }
        model.selectRole(ListRole.Viewer)
        model.email.setTextAndPlaceCursorAtEnd("  Zoe@Exemple.fr ")
        model.send()
        val state = model.uiState.await { it.message != null }
        assertEquals(ShareMessage.Sent("zoe@exemple.fr"), state.message)
        assertTrue(service.calls.contains("send:zoe@exemple.fr:viewer"))
        assertEquals("", model.email.text.toString())
        assertFalse(state.isSending)
    }

    @Test
    fun aServerRefusalStaysOnTheField() {
        val model = shareModel()
        model.uiState.await { it.load == ShareLoad.Loaded }
        service.failure = InviteErrorKind.AlreadyMember
        model.email.setTextAndPlaceCursorAtEnd("lea@exemple.fr")
        model.send()
        val state = model.uiState.await { it.emailError != null }
        assertEquals(InviteErrorKind.AlreadyMember, state.emailError)
        assertEquals("lea@exemple.fr", state.refusedEmail)
        // Le champ garde l'adresse ; la retaper efface l'erreur.
        assertEquals("lea@exemple.fr", model.email.text.toString())
        model.emailEdited()
        assertNull(model.uiState.value.emailError)
    }

    @Test
    fun anEmailThatDidNotLeaveOffersTheLink() {
        service.sent = SentInvitation(Uuid.random(), "parcourses://invitation#abc", sent = false, service.now)
        val model = shareModel()
        model.uiState.await { it.load == ShareLoad.Loaded }
        model.email.setTextAndPlaceCursorAtEnd("zoe@exemple.fr")
        model.send()
        assertEquals("parcourses://invitation#abc", model.uiState.await { it.mailFailLink != null }.mailFailLink)
        model.copyMailFailLink()
        val state = model.uiState.value
        assertEquals("parcourses://invitation#abc", state.clip)
        assertEquals(ShareMessage.Copied(fresh = false), state.message)
    }

    @Test
    fun copyingAPendingLinkMakesANewToken() {
        val model = shareModel()
        val invitation =
            model.uiState
                .await { it.load == ShareLoad.Loaded }
                .invitations
                .single()
        model.copyLink(invitation)
        val state = model.uiState.await { it.clip != null }
        assertEquals("parcourses://invitation#fresh", state.clip)
        assertEquals(ShareMessage.Copied(fresh = true), state.message)
        model.clipConsumed()
        assertNull(model.uiState.value.clip)
    }

    @Test
    fun changingAnAccessIsConfirmedAndOfflineIsSaid() {
        val model = shareModel()
        val lea =
            model.uiState
                .await { it.load == ShareLoad.Loaded }
                .members
                .last()
        model.setRole(lea, ListRole.Viewer)
        assertEquals(
            ShareMessage.RoleChanged("Léa", ListRole.Viewer),
            model.uiState.await { it.message != null }.message,
        )
        assertTrue(service.calls.contains("role:${lea.userId}:viewer"))
        model.messageShown()

        service.failure = InviteErrorKind.Offline
        model.remove(lea)
        assertEquals(ShareMessage.MemberOffline, model.uiState.await { it.message != null }.message)
        assertNull(model.uiState.await { it.busyId == null }.busyId)
    }

    @Test
    fun aMemberSeesTheMembersSheetAndCanLeave() {
        service.sharing = service.sharing.copy(role = ListRole.Editor, invitations = emptyList())
        val model = shareModel()
        assertFalse(model.uiState.await { it.load == ShareLoad.Loaded }.isOwner)
        model.leave()
        assertTrue(model.uiState.await { it.left }.left)
        assertTrue(service.calls.contains("leave:${service.listId}"))
    }

    @Test
    fun theSheetCannotOpenOffline() {
        service.failure = InviteErrorKind.Offline
        val model = shareModel()
        assertEquals(ShareLoad.Offline, model.uiState.await { it.load != ShareLoad.Loading }.load)
        model.retry()
        assertEquals(ShareLoad.Loaded, model.uiState.await { it.load == ShareLoad.Loaded }.load)
    }

    @Test
    fun aSignalReloadsTheOpenSheet() =
        runBlocking {
            val reloads = MutableSharedFlow<Set<String>>(extraBufferCapacity = 1)
            val model = shareModel(reloads)
            model.uiState.await { it.load == ShareLoad.Loaded }
            val before = service.calls.count { it == "listSharing" }
            service.sharing = service.sharing.copy(invitations = emptyList())
            reloads.emit(setOf(service.listId.toString()))
            assertTrue(
                model.uiState
                    .await { it.invitations.isEmpty() }
                    .invitations
                    .isEmpty(),
            )
            assertEquals(before + 1, service.calls.count { it == "listSharing" })
        }

    // endregion

    // region Invitations

    private val invitation =
        ReceivedInvitation(
            Uuid.random(),
            Uuid.random(),
            "Courses de la semaine",
            "Hadrien",
            ListRole.Editor,
            service.now,
        )

    @Test
    fun invitationsAreReadForAnEmailAccountOnly() {
        service.received = listOf(invitation)
        val email = MutableStateFlow(false)
        val model = tracked { InvitationsViewModel(service, email) }
        assertTrue(
            model.uiState.value.invitations
                .isEmpty(),
        )
        assertTrue(service.calls.isEmpty())
        email.value = true
        assertEquals(listOf(invitation), model.uiState.await { it.invitations.isNotEmpty() }.invitations)
    }

    @Test
    fun acceptingOpensTheList() {
        service.received = listOf(invitation)
        service.acceptance = InvitationAcceptance("accepted", invitation.listId, ListRole.Editor)
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.invitations.isNotEmpty() }
        model.accept(invitation)
        val state = model.uiState.await { it.openList != null }
        assertEquals(invitation.listId.toString(), state.openList)
        assertTrue(state.invitations.isEmpty())
        model.listOpened()
        assertNull(model.uiState.value.openList)
    }

    @Test
    fun anAcceptanceErrorStaysUnderTheCard() {
        service.received = listOf(invitation)
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.invitations.isNotEmpty() }
        service.failure = InviteErrorKind.Offline
        model.accept(invitation)
        val state = model.uiState.await { it.error != null }
        assertEquals(invitation.id.toString() to InvitationError.Offline, state.error)
        assertEquals(listOf(invitation), state.invitations)
        assertNull(state.accepting)
    }

    @Test
    fun decliningRemovesTheCard() {
        service.received = listOf(invitation)
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.invitations.isNotEmpty() }
        model.decline(invitation)
        assertTrue(
            model.uiState
                .await { it.invitations.isEmpty() }
                .invitations
                .isEmpty(),
        )
        assertTrue(service.calls.contains("decline:${invitation.id}"))
    }

    /** Refus visible pendant l'envoi ; une relecture partie avant ne ramène pas la carte. */
    @Test
    fun aRefusalIsShownThenTheCardStaysAway() {
        service.received = listOf(invitation)
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.invitations.isNotEmpty() }
        val slowRead = CompletableDeferred<Unit>()
        service.gate = slowRead
        model.refresh()
        val refusal = CompletableDeferred<Unit>()
        service.gate = refusal
        model.decline(invitation)
        assertEquals(invitation.id.toString(), model.uiState.value.declining)
        model.accept(invitation)
        assertTrue(service.calls.none { it.startsWith("accept") })
        refusal.complete(Unit)
        val declined = model.uiState.await { it.declining == null }
        assertTrue(declined.invitations.isEmpty())
        slowRead.complete(Unit)
        val read = model.uiState.await { !it.loading }
        assertTrue(read.invitations.isEmpty())
        // Renvoyée plus tard, la même invitation se revoit.
        service.gate = null
        model.refresh()
        assertEquals(listOf(invitation), model.uiState.await { it.invitations.isNotEmpty() }.invitations)
    }

    /** Refusée depuis son lien : sa carte part sans attendre le serveur. */
    @Test
    fun anInvitationDeclinedByItsLinkLeavesAtOnce() {
        service.received = listOf(invitation)
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.invitations.isNotEmpty() }
        val calls = service.calls.size
        model.invitationDeclined(invitation.id)
        assertTrue(
            model.uiState.value.invitations
                .isEmpty(),
        )
        assertEquals(calls, service.calls.size)
    }

    /** Réponses arrivées après une déconnexion, ou sous un autre compte : ignorées. */
    @Test
    fun anAnswerForAnotherAccountIsIgnored() {
        service.received = listOf(invitation)
        val email = MutableStateFlow(true)
        val ids = MutableStateFlow<String?>("anne")
        val late = CompletableDeferred<Unit>()
        service.gate = late
        val model = tracked { InvitationsViewModel(service, email, accountIds = ids) }
        assertTrue(model.uiState.value.loading)
        email.value = false
        assertFalse(model.uiState.await { !it.loading }.isLoaded)
        // Anonyme : rien n'est demandé.
        val calls = service.calls.size
        model.reload()
        assertEquals(calls, service.calls.size)

        service.received = emptyList()
        service.gate = null
        email.value = true
        assertTrue(
            model.uiState
                .await { it.isLoaded }
                .invitations
                .isEmpty(),
        )
        late.complete(Unit)
        assertTrue(
            model.uiState.value.invitations
                .isEmpty(),
        )

        // Anne vers Bruno sans repasser par un compte anonyme.
        service.received = listOf(invitation)
        model.reload()
        model.uiState.await { it.invitations.isNotEmpty() }
        service.gate = CompletableDeferred()
        ids.value = "bruno"
        assertTrue(
            model.uiState
                .await { !it.isLoaded }
                .invitations
                .isEmpty(),
        )
    }

    /** L'indicateur attend la dernière des relectures ; une réponse plus ancienne ne remplace pas la plus récente. */
    @Test
    fun twoReadsKeepTheIndicatorAndTheLatestAnswer() {
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.isLoaded }
        val silent = CompletableDeferred<Unit>()
        service.gate = silent
        model.reload()
        assertFalse(model.uiState.value.refreshing)
        service.received = listOf(invitation)
        val asked = CompletableDeferred<Unit>()
        service.gate = asked
        model.refresh()
        assertTrue(model.uiState.value.refreshing)
        asked.complete(Unit)
        val state = model.uiState.await { !it.refreshing }
        assertEquals(listOf(invitation), state.invitations)
        assertTrue(state.loading)
        silent.complete(Unit)
        assertEquals(listOf(invitation), model.uiState.await { !it.loading }.invitations)
    }

    /** Demandée, une relecture en échec se dit ; silencieuse, non. */
    @Test
    fun onlyARequestedReadSaysItFailed() {
        service.received = listOf(invitation)
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.isLoaded }
        service.failure = InviteErrorKind.Offline
        model.reload()
        assertFalse(model.uiState.await { !it.loading }.readFailed)
        service.failure = InviteErrorKind.Offline
        model.refresh()
        val state = model.uiState.await { it.readFailed }
        assertEquals(listOf(invitation), state.invitations)
        model.refresh()
        assertFalse(model.uiState.await { !it.readFailed }.refreshing)
    }

    /** Hors ligne, une relecture silencieuse en échec n'efface pas l'échec déjà dit : pas d'« Aucune invitation ». */
    @Test
    fun aSilentFailedReadKeepsTheShownFailure() {
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        model.uiState.await { it.isLoaded }
        service.failure = InviteErrorKind.Offline
        model.refresh()
        model.uiState.await { it.readFailed && !it.refreshing }
        service.failure = InviteErrorKind.Offline
        model.reload()
        assertTrue(model.uiState.await { !it.loading }.readFailed)
    }

    @Test
    fun aLinkForAnotherAddressWarnsFirst() {
        service.preview =
            InvitationPreview(
                status = "pending",
                inviterName = "Hadrien",
                role = ListRole.Editor,
                emailMatches = false,
                invitedEmailMasked = "c•••@exemple.fr",
            )
        val model = tracked { InvitationLinkViewModel("t".repeat(43), service) { "tom@exemple.fr" } }
        val state = model.uiState.await { !it.loading }
        assertEquals(InvitationCardState.OtherAddress, state.card)
        assertEquals("tom@exemple.fr", state.accountEmail)
        // L'avertissement d'abord : rien n'est accepté tant que la personne n'a pas confirmé.
        assertTrue(service.calls.none { it.startsWith("accept") })
        assertNull(state.openList)
        model.accept()
        assertEquals(service.listId.toString(), model.uiState.await { it.openList != null }.openList)
    }

    @Test
    fun anUnreadableSessionDoesNotBreakTheInvitation() {
        service.preview =
            InvitationPreview(status = "pending", inviterName = "Hadrien", role = ListRole.Editor, emailMatches = false)
        // Trousseau verrouillé : l'adresse du compte est illisible, l'avertissement s'affiche sans elle.
        val model = tracked { InvitationLinkViewModel("t".repeat(43), service) { error("SecureStorageLocked") } }
        val state = model.uiState.await { !it.loading }
        assertEquals(InvitationCardState.OtherAddress, state.card)
        assertNull(state.accountEmail)
        assertNull(state.error)
    }

    @Test
    fun aCancelledAccountReadIsNotSwallowed() {
        service.preview =
            InvitationPreview(status = "pending", inviterName = "Hadrien", role = ListRole.Editor, emailMatches = false)
        // Écran fermé pendant la lecture de l'adresse : l'annulation remonte, rien n'est publié après elle.
        val model =
            tracked {
                InvitationLinkViewModel(
                    "t".repeat(43),
                    service,
                ) { throw kotlinx.coroutines.CancellationException("fermé") }
            }
        val state = model.uiState.value
        assertTrue(state.loading)
        assertNull(state.preview)
    }

    /** Refus depuis un lien : seulement à mon adresse ; un échec garde la carte, un refus envoyé ferme l'écran. */
    @Test
    fun aLinkForMyAddressCanBeDeclined() {
        val id = Uuid.random()
        service.preview =
            InvitationPreview(status = "pending", invitationId = id, role = ListRole.Editor, emailMatches = true)
        val model = tracked { InvitationLinkViewModel("t".repeat(43), service) }
        assertTrue(model.uiState.await { !it.loading }.canDecline)
        service.failure = InviteErrorKind.Offline
        model.decline()
        assertEquals(InvitationError.Offline, model.uiState.await { it.error != null }.error)
        assertNull(model.uiState.value.declined)
        assertFalse(model.uiState.value.declining)
        val gate = CompletableDeferred<Unit>()
        service.gate = gate
        model.decline()
        assertTrue(model.uiState.value.declining)
        // Un second appui, ou « Accepter », n'envoie rien pendant le refus.
        model.decline()
        model.accept()
        gate.complete(Unit)
        assertEquals(id, model.uiState.await { it.declined != null }.declined)
        assertTrue(service.calls.none { it.startsWith("accept") })
        assertEquals(2, service.calls.count { it == "decline:$id" })
    }

    @Test
    fun aLinkForAnotherAddressCannotBeDeclined() {
        service.preview = InvitationPreview(status = "pending", invitationId = Uuid.random(), emailMatches = false)
        val model = tracked { InvitationLinkViewModel("t".repeat(43), service) }
        assertFalse(model.uiState.await { !it.loading }.canDecline)
        model.decline()
        assertTrue(service.calls.none { it.startsWith("decline") })
    }

    /** « Aucune invitation » ne se dit qu'après une lecture réussie ; la relecture demandée se voit, puis s'arrête. */
    @Test
    fun anEmptyListIsOnlyKnownOnceRead() {
        service.failure = InviteErrorKind.Offline
        val model = tracked { InvitationsViewModel(service, flowOf(true)) }
        assertFalse(model.uiState.await { !it.loading && service.calls.isNotEmpty() }.isLoaded)
        model.refresh()
        val read = model.uiState.await { it.isLoaded && !it.loading }
        assertFalse(read.refreshing)
        assertTrue(read.invitations.isEmpty())
    }

    @Test
    fun anExpiredLinkSaysSo() {
        service.preview = InvitationPreview(status = "expired", inviterName = "Hadrien")
        val model = tracked { InvitationLinkViewModel("t".repeat(43), service) }
        assertEquals(InvitationCardState.Expired, model.uiState.await { !it.loading }.card)
        assertTrue(service.calls.none { it.startsWith("accept") })
    }

    @Test
    fun aLinkWithoutTokenIsInvalid() {
        val model = tracked { InvitationLinkViewModel(null, service) }
        val state = model.uiState.value
        assertTrue(state.missing)
        assertEquals(InvitationCardState.Invalid, state.card)
    }

    // endregion

    // region Écran Liste

    private fun sharedDetail(
        listId: String,
        role: ListRole,
        online: Boolean = true,
        notices: List<AccessChange> = emptyList(),
    ): ListDetailViewModel {
        runBlocking {
            db.lists().setRole(listId, role)
            db.participants().upsertAll(
                listOf(
                    ListParticipantEntity(listId, OWNER, "Hadrien", ListRole.Owner, isMe = false),
                    ListParticipantEntity(listId, ME, "Léa", role, isMe = true),
                ),
            )
        }
        return tracked {
            ListDetailViewModel(
                listId = listId,
                lists = lists,
                products =
                    fr.parcourses.core.data.repository
                        .RoomProductRepository(db),
                categories =
                    fr.parcourses.core.data.repository
                        .RoomCategoryRepository(db),
                analyzer = analyzer,
                now = { clock },
                computation = kotlinx.coroutines.Dispatchers.Unconfined,
                sharingSources =
                    ListSharingSources(
                        participants = { db.participants().observe(it) },
                        isOnline = flowOf(online),
                        notices = flowOf(notices),
                    ),
            )
        }
    }

    @Test
    fun anItemChangedByAnotherMemberCarriesTheirInitial() {
        val list = runBlocking { lists.createList("Courses", clock) }
        val item = runBlocking { lists.addItem(list.id, "beurre", "beurre", "1", null, "dairy", clock) }
        runBlocking { db.items().upsert(checkNotNull(db.items().get(item.id)).copy(updatedBy = OWNER)) }
        val model = sharedDetail(list.id, ListRole.Editor)
        val state = model.uiState.await { it.sections.isNotEmpty() && it.sharing.isShared }
        val row =
            state.sections
                .single()
                .items
                .single()
        assertEquals("H", row.authorMark)
        assertEquals("Hadrien", row.authorName)
        assertEquals("Hadrien", state.sharing.lastChange?.authorName)
        assertEquals(listOf("H"), state.sharing.others.map { it.label })
        assertTrue(state.sharing.capabilities.canEditItems)
        assertFalse(state.sharing.capabilities.canShare)
    }

    /** Ma modification plus récente que celle de Hadrien : plus de « Modifiée par Hadrien », comme sur iOS. */
    @Test
    fun myLaterChangeHidesTheLastChangeOfAnotherMember() {
        val list = runBlocking { lists.createList("Courses", clock) }
        val item = runBlocking { lists.addItem(list.id, "beurre", "beurre", "1", null, "dairy", clock) }
        runBlocking { db.items().upsert(checkNotNull(db.items().get(item.id)).copy(updatedBy = OWNER)) }
        runBlocking { lists.addItem(list.id, "pain", "pain", null, null, "bakery", clock + 1.minutes) }
        val model = sharedDetail(list.id, ListRole.Editor)
        val state = model.uiState.await { it.sections.sumOf { s -> s.items.size } == 2 && it.sharing.isShared }
        assertNull(state.sharing.lastChange)
    }

    @Test
    fun aViewerReadsOnlyAndSeesTheOfflineBanner() {
        val list = runBlocking { lists.createList("Courses", clock) }
        val model = sharedDetail(list.id, ListRole.Viewer, online = false)
        val state = model.uiState.await { it.sharing.isShared }
        assertFalse(state.sharing.capabilities.canEditItems)
        assertFalse(state.sharing.capabilities.canShop)
        assertTrue(state.sharing.isOffline)
        assertEquals("Hadrien", state.sharing.ownerName)

        // Une saisie qui partirait quand même est refusée par le dépôt : rien n'est ajouté, l'erreur est montrée.
        model.input.setTextAndPlaceCursorAtEnd("beurre")
        model.submit()
        assertEquals("Cette liste est en lecture seule.", model.uiState.await { it.errorDetail != null }.errorDetail)
        assertTrue(runBlocking { lists.items(list.id) }.isEmpty())
    }

    @Test
    fun theAccessNoticeOfTheListIsShown() {
        val list = runBlocking { lists.createList("Courses", clock) }
        val notice = AccessChange.Downgraded(list.id, "Hadrien", 2)
        val model =
            sharedDetail(list.id, ListRole.Viewer, notices = listOf(AccessChange.Removed("autre", "Autre"), notice))
        assertEquals(
            notice,
            model.uiState
                .await { it.sharing.notice != null }
                .sharing.notice,
        )
    }

    // endregion

    private companion object {
        const val OWNER = "22222222-2222-4222-8222-222222222222"
        const val ME = "11111111-1111-4111-8111-111111111111"
    }
}
