package fr.parcourses.app

import android.app.ActivityManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import fr.parcourses.core.designsystem.LocalMenuImages
import fr.parcourses.core.designsystem.ParcoursesTheme

/** Seule activité de l'app : le thème, puis la navigation. */
@OptIn(ExperimentalComposeUiApi::class)
class MainActivity : ComponentActivity() {
    private val container get() = (application as ParcoursesApp).container

    /** La visite ouverte est à reprendre. Gardé par une recréation faite avant l'ouverture de la base (#226). */
    private var resumesVisit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        // Navigation à trois boutons : chaque écran pose déjà son fond derrière eux, sans le voile du système.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && relayToOwnTask(intent)) return
        // Sans état sauvegardé : lancement à froid, la seule occasion de reprendre une visite restée ouverte.
        val coldStart = savedInstanceState == null
        // Une recréation garde l'intention du lancement : le lien n'est suivi qu'une fois. Lancée par la Live Update,
        // l'app ouvre la pile du lien (`[Lists, Shopping]`) et non celle de la reprise au lancement.
        val linked = coldStart && offerLink(intent)
        resumesVisit = savedInstanceState?.getBoolean(KEY_RESUMES_VISIT) ?: !linked
        setContent {
            ParcoursesTheme {
                // Les `testTag` deviennent des identifiants de ressource : UI Automator (Baseline Profile,
                // Macrobenchmark) les retrouve sur l'APK minifié. Les dialogues, fenêtres à part, n'en héritent pas.
                Box(Modifier.semantics { testTagsAsResourceId = true }) {
                    val storage by container.storage.state.collectAsState()
                    when (val state = storage) {
                        StorageState.Opening -> {
                            StorageOpeningView()
                        }

                        StorageState.Ready -> {
                            CompositionLocalProvider(LocalMenuImages provides container.menuImages?.cache) {
                                ParcoursesNavHost(container, coldStart = resumesVisit)
                            }
                        }

                        is StorageState.Failed -> {
                            StoreFailureView(state, onRetry = container::retryStorage)
                        }
                    }
                }
            }
        }
    }

    // `singleTop` : la Live Update ou le lien d'invitation touché pendant que l'app est ouverte arrive ici, comme un
    // lien relayé depuis la tâche d'une autre app (#120).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        offerLink(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_RESUMES_VISIT, resumesVisit && !container.storage.isReady)
    }

    override fun onStart() {
        super.onStart()
        container.onForeground()
    }

    /**
     * Lien ouvert par une autre app sans FLAG_ACTIVITY_NEW_TASK (navigateur intégré, #120) : cette instance est née
     * dans la tâche de l'appelant, et celle que l'on retrouve depuis les apps récentes ne montrerait pas le lien. Il
     * est relancé vers la tâche de Parcourses ([AppLinkIntents.relayed]), où l'instance ouverte le reçoit par
     * [onNewIntent], puis cette instance se ferme sans rien afficher ni suivre le lien. `true` si le lien est relayé.
     */
    private fun relayToOwnTask(intent: Intent?): Boolean {
        val relayed =
            AppLinkIntents
                .relayed(intent, this, container.invitationLinks.httpsHost)
                ?.takeUnless { isTaskRoot || isInOwnTask() }
        relayed?.let {
            startActivity(it)
            finish()
        }
        return relayed != null
    }

    /** Tâche de Parcourses : `appTasks` liste les tâches de l'app, pas celle d'une autre app qui nous héberge. */
    private fun isInOwnTask(): Boolean =
        getSystemService(ActivityManager::class.java).appTasks.any { task ->
            // La tâche peut disparaître entre la liste et sa lecture : `getTaskInfo` lève alors une exception.
            val info = runCatching { task.taskInfo }.getOrNull() ?: return@any false
            val id =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.taskId
                } else {
                    @Suppress("DEPRECATION") // seul identifiant de la tâche avant Android 10
                    info.persistentId
                }
            id == taskId
        }

    /**
     * `true` si l'intention est un lien de la Live Update, transmis à la navigation. Une tâche ouverte par la
     * notification garde ce lien comme intention de départ : relancée depuis les apps récentes, elle ne le rejoue pas.
     */
    private fun offerLink(intent: Intent?): Boolean {
        offerMenus(intent)
        if (offerPairing(intent) || offerInvitation(intent) || offerRecipe(intent)) return false
        val visitId = AppLinkIntents.shoppingVisit(intent)
        visitId?.let(container::offerShoppingLink)
        return visitId != null
    }

    /** Widget des minuteurs, vide (#308). Rouverte depuis les apps récentes, l'activité retrouve cette intention. */
    private fun offerMenus(intent: Intent?) {
        if (intent?.action != RecipeTimersWidget.OPEN_MENUS) return
        val isReplayed = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!isReplayed) container.recipeNotifications.opensMenus.value = true
        intent.action = null
    }

    private fun offerPairing(intent: Intent?): Boolean {
        val pairing = AppLinkIntents.pairing(intent) ?: return false
        container.offerPairing(pairing)
        intent?.data = null
        return true
    }

    /** Notification de recette touchée (#243). Une visite ouverte se reprend dessous. */
    private fun offerRecipe(intent: Intent?): Boolean {
        val destination = RecipeDestination.of(intent) ?: return false
        container.recipeNotifications.receive(destination)
        // Ouvrir la recette depuis l'alarme coupe sa sonnerie (#308).
        RecipeStepNotifications.timerId(intent)?.let(RecipeStepNotifications(this)::acknowledge)
        intent?.removeExtra(RecipeDestination.KEY)
        return true
    }

    private fun offerInvitation(intent: Intent?): Boolean {
        // Invitation (#87) : `parcourses://invitation#<jeton>`, ou App Link https sur l'hôte configuré (lot 87.7). Le
        // jeton reste en mémoire ; l'intention est vidée pour qu'une recréation ne le rejoue pas.
        val token = AppLinkIntents.invitationToken(intent, container.invitationLinks.httpsHost) ?: return false
        container.offerInvitation(token)
        intent?.data = null
        return true
    }

    private companion object {
        const val KEY_RESUMES_VISIT = "resumes-visit"
    }
}
