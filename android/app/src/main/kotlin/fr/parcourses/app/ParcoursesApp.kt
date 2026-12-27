package fr.parcourses.app

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import fr.parcourses.core.data.sync.SyncWorkerFactory
import fr.parcourses.core.designsystem.StandardPhotos
import fr.parcourses.feature.shopping.live.LiveUpdateHost
import fr.parcourses.feature.shopping.live.ShoppingLiveUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Racine de l'app : le [container] est unique par processus (une seule connexion anonyme à la fois). */
open class ParcoursesApp :
    Application(),
    Configuration.Provider,
    LiveUpdateHost {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val container: AppContainer by lazy { createContainer() }

    /** Conteneur du processus. Les tests Robolectric de [MainActivity] le remplacent par un build à base en mémoire. */
    protected open fun createContainer(): AppContainer = AppContainer(this)

    // Le receiver de la Live Update retrouve ici l'instance unique du contrôleur.
    override val liveUpdates: ShoppingLiveUpdates get() = container.liveUpdates

    // WorkManager lit cette configuration à son démarrage, avant `onCreate` : le conteneur reste paresseux.
    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setWorkerFactory(
                    SyncWorkerFactory(
                        engine = { container.engine },
                        scheduler = container.scheduler,
                        isStorageReady = { container.storage.awaitOpened() },
                    ),
                ).build()

    override fun onCreate() {
        super.onCreate()
        container.start(appScope)
        // Photos et rayons des ingrédients lus hors du fil principal (`appScope` : `Default`), avant la première liste
        // ou recette ouverte.
        appScope.launch { StandardPhotos.warmUp() }
        val alerts = RecipeStepNotifications(this)
        val alarmAccess = RecipeAlarmAccess(alerts)
        alerts.rearmFuture()
        // Une fois la base ouverte : ajouté au premier plan, l'observateur reçoit aussitôt `onStart`.
        appScope.launch(Dispatchers.Main) {
            container.storage.awaitReady()
            ProcessLifecycleOwner.get().lifecycle.addObserver(foregroundObserver(alarmAccess))
        }
    }

    /** Canal temps réel du partage (#87 §6.6) : ouvert au premier plan de l'app, fermé en arrière-plan. */
    private fun foregroundObserver(alarmAccess: RecipeAlarmAccess) =
        object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                alarmAccess.onForeground()
                container.realtime?.foreground()
                container.onProcessForeground()
            }

            override fun onStop(owner: LifecycleOwner) {
                container.realtime?.background()
                container.onBackground()
            }
        }
}
