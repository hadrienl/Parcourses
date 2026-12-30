package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.feature.lists.HomeUi
import fr.parcourses.feature.lists.ListsScreen
import fr.parcourses.feature.lists.ListsUiState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Modales au thème Marché (#226) : « Nouvelle liste », ouverte depuis Mes listes. Elle s'ouvrait hors de la surface
 * Marché et gardait le ticket (police à chasse fixe, bleu). Tout l'écran est capturé, la boîte vivant dans sa propre
 * fenêtre ; police à 200 % par la configuration, comme [PurgeFailureScreenshotTest].
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
@OptIn(ExperimentalRoborazziApi::class)
class ModalsScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val lists =
        ListsUiState(
            lists = listOf(ListSummary("1", "Courses de la semaine", remaining = 7, total = 9)),
            isLoaded = true,
        )

    /** Mercredi 9 décembre 2026, 19 h : en-tête fixe, quelle que soit l'heure du test. */
    private val home = HomeUi(now = LocalDateTime.of(2026, 12, 9, 19, 0))

    private fun newList(
        name: String,
        dark: Boolean = false,
    ) {
        rule.setContent {
            ParcoursesTheme(darkTheme = dark) { ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = home) }
        }
        // Horloge figée : le curseur du champ clignote sans fin, et la boîte se remesure à chaque image sous Robolectric
        // (voir `MenusJourneyTest`) ; l'attente de repos n'aboutirait jamais.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Nouvelle liste").performClick()
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        captureScreenRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Test
    fun newListLight() = newList("modal-new-list-light")

    @Test
    fun newListDark() = newList("modal-new-list-dark", dark = true)

    @Test
    @Config(fontScale = 2f)
    fun newListLarge() = newList("modal-new-list-200")

    /** « Faire les courses » (#226, écart 6) : dates au calendrier, texte d'iOS ; sans champ de texte, elle se pose. */
    private fun period(
        name: String,
        dark: Boolean = false,
    ) {
        val state =
            MenusState(null, ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("p", 0), {})
        state.dialog = "period"
        val monday = LocalDate.of(2026, 12, 14)
        rule.setContent { ParcoursesTheme(darkTheme = dark) { MenuDialogs(state, monday, today = monday) {} } }
        captureScreenRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Test
    fun periodLight() = period("modal-menus-period-light")

    @Test
    fun periodDark() = period("modal-menus-period-dark", dark = true)

    @Test
    @Config(fontScale = 2f)
    fun periodLarge() = period("modal-menus-period-200")

    /** Agent connecté avec l'écriture (#385) : la demande à lui faire, puis les menus. */
    private fun connected(
        name: String,
        dark: Boolean = false,
    ) {
        val server = MenusServer()
        server.answers["calendars_list"] =
            Json.parseToJsonElement("""{"calendars":[{"id":"c1","name":"Maison","role":"owner"}]}""").jsonObject
        val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
        runBlocking {
            state.claim()
            state.rights["c1"] = true
            state.decide(approve = true)
            state.followDelivery()
        }
        rule.setContent {
            ParcoursesTheme(darkTheme = dark) { PairingDialog(state, null, PairingActions({}, {}, {})) }
        }
        captureScreenRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Test
    fun connectedLight() = connected("modal-agent-connected-light")

    @Test
    fun connectedDark() = connected("modal-agent-connected-dark", dark = true)

    @Test
    @Config(fontScale = 2f)
    fun connectedLarge() = connected("modal-agent-connected-200")

    /** Aucun calendrier (#396) : le premier se nomme sur place. */
    private fun firstCalendar(
        name: String,
        dark: Boolean = false,
        calendarName: String = DEFAULT_CALENDAR_NAME,
    ) {
        val state = PairingState(PairingSecret(null, "7K3M9QXZ"), MenusServer())
        runBlocking { state.claim() }
        state.first.name = calendarName
        state.confirmed = true
        var shown by mutableStateOf(false)
        rule.setContent {
            ParcoursesTheme(darkTheme = dark) { if (shown) PairingDialog(state, null, PairingActions({}, {}, {})) }
        }
        // Horloge figée avant l'ouverture, comme pour « Nouvelle liste » : la boîte a un champ de texte.
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread {
            shown = true
            // Sans attente de repos, personne d'autre ne prévient Compose : la capture serait vide.
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        captureScreenRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Test
    fun firstCalendarLight() = firstCalendar("modal-agent-first-calendar-light")

    @Test
    fun firstCalendarDark() = firstCalendar("modal-agent-first-calendar-dark", dark = true)

    @Test
    fun firstCalendarUnnamed() = firstCalendar("modal-agent-first-calendar-unnamed", calendarName = "")

    @Test
    @Config(fontScale = 2f)
    fun firstCalendarLarge() = firstCalendar("modal-agent-first-calendar-200")

    /** « Minuteur arrêté » (#226, écart 13) : bandeau en tête, comme iOS, et non plus une boîte bloquante. */
    private fun stoppedTimers(
        name: String,
        dark: Boolean = false,
    ) {
        val state =
            MenusState(null, ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("p", 0), {})
        state.stoppedTimers =
            listOf(
                RecipeStoppedTimer(java.util.UUID(0, 1), "Gâteau au chocolat", 3, removed = false),
                RecipeStoppedTimer(java.util.UUID(0, 2), "Ratatouille", 1, removed = true),
            )
        rule.setContent {
            ParcoursesTheme(darkTheme = dark) {
                KitchenTheme {
                    Column(Modifier.fillMaxSize().background(Kitchen.colors.canvas)) { StoppedTimersBanner(state) }
                }
            }
        }
        captureScreenRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Test
    fun stoppedTimersLight() = stoppedTimers("banner-timers-stopped-light")

    @Test
    fun stoppedTimersDark() = stoppedTimers("banner-timers-stopped-dark", dark = true)

    @Test
    @Config(fontScale = 2f)
    fun stoppedTimersLarge() = stoppedTimers("banner-timers-stopped-200")

    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    private companion object {
        const val SETTLE_MS = 1_000L
    }
}
