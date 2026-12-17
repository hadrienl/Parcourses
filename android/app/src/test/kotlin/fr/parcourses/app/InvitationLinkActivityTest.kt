package fr.parcourses.app

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAppTask

/**
 * Lien d'invitation reçu par [MainActivity] (#87, lot 87.7), dans l'application de l'app (base en mémoire, sans
 * Supabase) : lancement par l'alias des App Links, second lien par `onNewIntent`, puis recréation sans rejeu ; lien
 * ouvert sans `FLAG_ACTIVITY_NEW_TASK` dans la tâche d'une autre app, relayé vers celle de Parcourses (#120). Sans
 * Supabase, la carte montre « n'est plus valable », ce qui suffit à savoir que l'écran `Route.Invitation` est ouvert
 * sur le jeton.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = InMemoryParcoursesApp::class)
class InvitationLinkActivityTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<InMemoryParcoursesApp>()
    private val container get() = app.container
    private val host = BuildConfig.INVITATION_HOST
    private val first = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCde"
    private val second = "ZyXwVuTsRqPoNmLkJiHgFeDcBa9876543210_-ZyXwV"

    @Before
    fun setUp() {
        // Compte e-mail : la carte s'ouvre directement, sans passer par la connexion.
        container.accountKind.write(AccountKind.Email)
    }

    /** Lien https sur l'hôte du build si le build en a un, sinon le schéma (même écran, même chemin dans l'app). */
    private fun link(token: String) =
        if (host.isNotEmpty()) "https://$host/i/#$token" else "parcourses://invitation#$token"

    /** L'intention telle que le système la remet : composant de l'alias (https) ou de l'activité (schéma). */
    private fun delivered(token: String): Intent {
        val component = if (host.isNotEmpty()) INVITATION_ALIAS else MainActivity::class.java.name
        return viewIntent(link(token)).setComponent(ComponentName(app.packageName, component))
    }

    private fun invitationScreens() = rule.onAllNodesWithTag(TAG_INVITATION_CLOSE).fetchSemanticsNodes().size

    private fun awaitInvitation(token: String) {
        rule.waitUntil(5_000) { container.pendingInvitation.value == token && invitationScreens() > 0 }
        rule.waitForIdle()
        // Un seul écran d'invitation : celui du dernier lien.
        assertEquals(1, invitationScreens())
    }

    @Test
    fun aLinkOpensTheInvitationThenASecondLinkReplacesItAndARecreationReplaysNothing() {
        ActivityScenario.launch<MainActivity>(delivered(first)).use { scenario ->
            awaitInvitation(first)
            // L'intention est vidée : une recréation ne retrouve pas le lien.
            scenario.onActivity { assertNull(it.intent.data) }

            // `singleTop` : le second lien arrive dans l'activité ouverte et remplace l'écran du premier.
            scenario.onActivity { activity ->
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, delivered(second))
            }
            awaitInvitation(second)

            // Invitation fermée, puis recréation (rotation, thème) : aucun lien rejoué, aucun écran rouvert.
            rule.onNodeWithTag(TAG_INVITATION_CLOSE).performClick()
            rule.waitUntil(5_000) { invitationScreens() == 0 }
            assertNull(container.pendingInvitation.value)
            scenario.recreate()
            rule.waitForIdle()
            assertEquals(0, invitationScreens())
            assertNull(container.pendingInvitation.value)
        }
    }

    /**
     * #120 : une app ouvre le lien dans sa propre tâche, sans `FLAG_ACTIVITY_NEW_TASK`. L'instance née là (pas racine
     * de sa tâche, absente des tâches de l'app) relance le lien vers la tâche de Parcourses et se ferme sans le
     * suivre ;
     * le lien relancé ouvre la carte.
     */
    @Test
    fun aLinkOpenedInAnotherAppsTaskIsRelayedToTheParcoursesTask() {
        val incoming = delivered(first)
        assertEquals(0, incoming.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        val controller = Robolectric.buildActivity(MainActivity::class.java, incoming)
        // Tâche de l'appelant : l'activité n'en est pas la racine, et `appTasks` (vide ici) ne la connaît pas.
        shadowOf(controller.get()).setIsTaskRoot(false)
        controller.create()

        val relay = controller.get()
        assertTrue(relay.isFinishing)
        // L'instance relais ne suit pas le lien : l'instance de la tâche de Parcourses s'en charge.
        assertNull(container.pendingInvitation.value)
        val relayed = checkNotNull(shadowOf(relay).nextStartedActivity)
        // Le composant reçu est gardé (alias des App Links ou MainActivity), avec seulement l'action et l'adresse.
        assertEquals(relay.intent.component, relayed.component)
        assertEquals(Intent.ACTION_VIEW, relayed.action)
        assertEquals(link(first), relayed.dataString)
        assertNull(relayed.extras)
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        assertEquals(flags, relayed.flags and flags)
        controller.destroy()

        // Dans la tâche de Parcourses, le lien relayé ouvre la carte. Sa livraison à une instance déjà ouverte passe par
        // `onNewIntent`, comme le second lien du premier test. (Un `ActivityScenario` lancé par l'alias perd son
        // activité si elle reçoit une intention vers `MainActivity`, d'où ce lancement direct.)
        ActivityScenario.launch<MainActivity>(relayed).use { awaitInvitation(first) }
    }

    @Test
    fun aLinkInTheParcoursesTaskIsNotRelayed() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, delivered(first))
        val activity = controller.get()
        // Seconde instance posée dans la tâche de Parcourses : pas racine, mais la tâche est bien la nôtre.
        shadowOf(activity).setIsTaskRoot(false)
        val info =
            ActivityManager.RecentTaskInfo().apply {
                taskId = activity.taskId
                @Suppress("DEPRECATION")
                persistentId = activity.taskId
            }
        val task = ShadowAppTask.newInstance().also { shadowOf(it).setTaskInfo(info) }
        shadowOf(app.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(task))
        controller.create()

        assertFalse(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(first, container.pendingInvitation.value)
        controller.destroy()
    }

    @Test
    fun anAddressThatIsNotALinkIsNotRelayed() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, viewIntent("https://autre.example/x"))
        shadowOf(controller.get()).setIsTaskRoot(false)
        controller.create()

        assertFalse(controller.get().isFinishing)
        assertNull(shadowOf(controller.get()).nextStartedActivity)
        controller.destroy()
    }

    @Test
    fun aLinkReplayedFromRecentAppsOpensNoInvitation() {
        val replayed = delivered(first).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        ActivityScenario.launch<MainActivity>(replayed).use {
            // Base ouverte et accueil affiché : sans cette attente, l'absence d'invitation ne prouverait rien.
            rule.waitUntil(5_000) { rule.onAllNodesWithTag("lists-account").fetchSemanticsNodes().isNotEmpty() }
            rule.waitForIdle()
            assertEquals(0, invitationScreens())
            assertNull(container.pendingInvitation.value)
        }
    }

    private companion object {
        /** `TAG_INVITATION_CLOSE` de `:feature:lists` (interne au module) : barre de l'écran d'une invitation. */
        const val TAG_INVITATION_CLOSE = "invitation-close"
    }
}

/** [ParcoursesApp] sans Supabase et sur une base en mémoire : le pilote SQLite embarqué n'existe pas sous Robolectric. */
class InMemoryParcoursesApp : ParcoursesApp() {
    override fun createContainer(): AppContainer =
        AppContainer(this, config = null) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }
}
