package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.network.dto.ListParticipant
import fr.parcourses.core.network.dto.ListSharing
import fr.parcourses.core.network.dto.ReceivedInvitation
import fr.parcourses.feature.lists.HomeUi
import fr.parcourses.feature.lists.InvitationModeration
import fr.parcourses.feature.lists.InvitationsUiState
import fr.parcourses.feature.lists.ItemRow
import fr.parcourses.feature.lists.ItemSection
import fr.parcourses.feature.lists.ItemSuggestion
import fr.parcourses.feature.lists.ListDetailScreen
import fr.parcourses.feature.lists.ListDetailUiState
import fr.parcourses.feature.lists.ListsInvitationsUi
import fr.parcourses.feature.lists.ListsScreen
import fr.parcourses.feature.lists.ListsUiState
import fr.parcourses.feature.lists.MenuModeration
import fr.parcourses.feature.lists.MenusActions
import fr.parcourses.feature.lists.MenusUi
import fr.parcourses.feature.lists.MenusView
import fr.parcourses.feature.lists.ShareListActions
import fr.parcourses.feature.lists.ShareListScreen
import fr.parcourses.feature.lists.ShareListUiState
import fr.parcourses.feature.lists.ShareLoad
import fr.parcourses.feature.lists.SuggestionReporting
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Captures de « Signaler » et « Bloquer » (#173, maquette `design/173-signaler-bloquer.html`) : menus « ⋮ », feuilles
 * de confirmation (fenêtres à part : tout l'écran est capturé), suggestion du catalogue, section Contact d'À propos.
 * Clair, sombre, police à 200 %. Mêmes tâches que [ScreenshotTest].
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
@OptIn(ExperimentalRoborazziApi::class)
class ModerationScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val now = Instant.parse("2026-12-08T09:41:00Z")
    private val camille = Uuid.parse("44444444-4444-4444-8444-444444444444")
    private val me = Uuid.parse("11111111-1111-4111-8111-111111111111")
    private val leo = Uuid.parse("66666666-6666-4666-8666-666666666666")

    private fun compose(
        dark: Boolean,
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ParcoursesTheme(darkTheme = dark) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(SETTLE_MS)
    }

    /** Capture de tout l'écran : menus et dialogues vivent dans leur propre fenêtre. */
    private fun captureScreen(name: String) {
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        rule.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    // region Invitation reçue

    private val invitation =
        ReceivedInvitation(
            Uuid.parse("55555555-5555-4555-8555-555555555555"),
            Uuid.random(),
            "Courses du week-end",
            "Camille",
            ListRole.Editor,
            now + 6.days,
            inviterId = camille,
        )

    @Composable
    private fun ListsWithInvitation() =
        ListsScreen(
            ListsUiState(
                lists =
                    listOf(
                        ListSummary("1", "Courses de la semaine", 7, 9, ListRole.Owner, listOf("Léa")),
                        ListSummary("2", "Apéro de samedi", 0, 4),
                    ),
                isLoaded = true,
            ),
            {},
            {},
            { _, _ -> },
            {},
            {},
            // Heure figée : l'en-tête d'Aujourd'hui suit sinon la date du test (#226).
            home = HomeUi(now = LocalDateTime.of(2026, 12, 9, 19, 0)),
            invitations =
                ListsInvitationsUi(
                    state = InvitationsUiState(invitations = listOf(invitation)),
                    moderation = InvitationModeration(onReport = { _, _ -> }, onBlock = {}),
                ),
        )

    private fun openInvitationMenu(
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) {
        compose(dark, fontScale) { ListsWithInvitation() }
        rule.onNodeWithContentDescription("Plus d’actions pour Camille").performClick()
    }

    @Test
    fun invitationMenu() {
        openInvitationMenu()
        captureScreen("moderation-invitation-menu-light")
    }

    @Test
    fun invitationReport() {
        openInvitationMenu()
        rule.onNodeWithText("Signaler l’invitation").performClick()
        captureScreen("moderation-invitation-report-light")
    }

    /** Police par la configuration aussi : une `LocalDensity` ne passerait pas dans la fenêtre du dialogue. */
    @Test
    @Config(fontScale = 2f)
    fun invitationReportLarge() {
        openInvitationMenu(fontScale = 2f)
        rule.onNodeWithText("Signaler l’invitation").performClick()
        captureScreen("moderation-invitation-report-200")
    }

    @Test
    fun invitationBlockDark() {
        openInvitationMenu(dark = true)
        rule.onNodeWithText("Bloquer Camille").performClick()
        captureScreen("moderation-invitation-block-dark")
    }

    // endregion

    // region Membres d'une liste partagée

    private val memberShare =
        ShareListUiState(
            listName = "Courses du week-end",
            load = ShareLoad.Loaded,
            sharing =
                ListSharing(
                    listId = Uuid.random(),
                    role = ListRole.Editor,
                    owner = ListParticipant(camille, "Camille"),
                    members =
                        listOf(
                            ListParticipant(me, "Hadrien", ListRole.Editor, isMe = true, joinedAt = now - 2.days),
                            ListParticipant(leo, "Léo", ListRole.Viewer, joinedAt = now - 1.days),
                        ),
                ),
        )

    @Composable
    private fun Members() = ShareListScreen(memberShare, TextFieldState(), ShareListActions(canModerate = true))

    @Test
    fun membersLight() {
        compose(dark = false, fontScale = 1f) { Members() }
        rule.onRoot().captureRoboImage("src/test/screenshots/moderation-members-light.png", roborazziOptions = options)
    }

    @Test
    fun membersLarge() {
        compose(dark = false, fontScale = 2f) { Members() }
        rule.onRoot().captureRoboImage("src/test/screenshots/moderation-members-200.png", roborazziOptions = options)
    }

    @Test
    fun memberMenuDark() {
        compose(dark = true, fontScale = 1f) { Members() }
        rule.onNodeWithContentDescription("Plus d’actions pour Camille").performClick()
        captureScreen("moderation-member-menu-dark")
    }

    @Test
    fun reportList() {
        compose(dark = false, fontScale = 1f) { Members() }
        rule.onNodeWithText("Signaler la liste").performClick()
        captureScreen("moderation-report-list-light")
    }

    // endregion

    // region Suggestion du catalogue

    private val detail =
        ListDetailUiState(
            name = "Apéro de samedi",
            sections =
                listOf(
                    ItemSection(
                        "produce",
                        "Fruits et légumes",
                        listOf(ItemRow("1", "Tomates cerises", null, "produce", "tomates cerises", false)),
                    ),
                    ItemSection(
                        "savory-grocery",
                        "Épicerie salée",
                        listOf(
                            ItemRow("2", "Houmous", null, "savory-grocery", "houmous", false),
                            ItemRow("3", "Chips", null, "savory-grocery", "chips", false),
                        ),
                    ),
                ),
            suggestions =
                listOf(
                    ItemSuggestion("yaourt", "yaourt", null, "dairy", 3, now - 2.days),
                    ItemSuggestion("yakitori", "yakitori", "77777777-7777-4777-8777-777777777777", null, 0, null),
                ),
            isLoaded = true,
        )

    private fun suggestions(
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) {
        compose(dark, fontScale) {
            ListDetailScreen(
                detail,
                TextFieldState("ya"),
                {},
                {},
                {},
                {},
                {},
                {},
                onStartShopping = {},
                suggestionReporting = SuggestionReporting(),
            )
        }
        rule.onNodeWithContentDescription("Ajouter yakitori").performTouchInput { longClick() }
    }

    @Test
    fun suggestionMenu() {
        suggestions()
        captureScreen("moderation-suggestion-menu-light")
    }

    /**
     * Texte agrandi à 200 % : le menu reste accroché à la pastille, au-dessus du dock empilé. Par la configuration
     * aussi : une `LocalDensity` ne passerait pas dans la fenêtre du menu.
     */
    @Test
    @Config(fontScale = 2f)
    fun suggestionMenuDarkLarge() {
        suggestions(dark = true, fontScale = 2f)
        captureScreen("moderation-suggestion-menu-dark-200")
    }

    @Test
    fun suggestionReportDark() {
        suggestions(dark = true)
        rule.onNodeWithText("Signaler «\u00a0yakitori\u00a0»").performClick()
        captureScreen("moderation-suggestion-report-dark")
    }

    // endregion

    // region Menus (lot 3)

    private val week = LocalDate.of(2026, 12, 7)

    private fun menus(
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) = compose(dark, fontScale) {
        MenusView(
            MenusUi(
                MenuSnapshot(
                    calendars = listOf(MenuCalendar("c", "Menus du foyer", "editor", ownerId = "camille")),
                    invitations = listOf(MenuInvitation("i", "Menus d’été", "camille", "Camille")),
                ),
                "c",
                week,
                week,
                ownerName = "Camille",
            ),
            MenusActions(moderation = MenuModeration()),
        )
    }

    @Test
    fun calendarInvitationMenu() {
        menus()
        rule.onNodeWithContentDescription("Plus d’actions pour Camille").performClick()
        captureScreen("moderation-calendar-invitation-menu-light")
    }

    @Test
    fun calendarMenuDark() {
        menus(dark = true)
        rule.onNodeWithContentDescription("Actions du calendrier").performClick()
        captureScreen("moderation-calendar-menu-dark")
    }

    @Test
    @Config(fontScale = 2f)
    fun calendarReportLarge() {
        menus(fontScale = 2f)
        rule.onNodeWithContentDescription("Actions du calendrier").performClick()
        rule.onNodeWithText("Signaler le calendrier").performClick()
        captureScreen("moderation-calendar-report-200")
    }

    // endregion

    // region À propos

    @Test
    fun aboutContact() {
        compose(dark = false, fontScale = 1f) { AboutScreen("1.0 (1)", {}) }
        rule.onNodeWithText("Règles d’utilisation").performScrollTo()
        rule.onRoot().captureRoboImage(
            "src/test/screenshots/moderation-about-contact-light.png",
            roborazziOptions = options,
        )
    }

    // endregion

    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    private companion object {
        const val SETTLE_MS = 1_000L
    }
}
