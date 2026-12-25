package fr.parcourses.app

import android.content.SharedPreferences
import android.util.Log
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlin.time.Duration

/** Ce que dit une relecture des menus faite sans écran (#230). */
internal sealed interface RecipeStartReading {
    /** Menus du serveur, de tous les calendriers que [accountId] peut lire. */
    data class Fresh(
        val accountId: String,
        val entries: List<RecipeStart.Entry>,
    ) : RecipeStartReading

    /** Pas de réponse utilisable. [accountId] : compte gardé sur l'appareil, `null` s'il est inconnu. */
    data class NoAnswer(
        val accountId: String?,
    ) : RecipeStartReading

    /** Pas de compte e-mail, ou compte en train d'être quitté : aucun rappel à poser ni à montrer. */
    data object Closed : RecipeStartReading
}

/**
 * Menus relus sans écran, pour les rappels « à lancer la veille » (#230). Rien n'est gardé : le cache des menus et ses
 * photos restent à [MenusState].
 */
internal class RecipeStartMenus(
    private val gateway: RemoteGateway,
    private val cache: SharedPreferences,
    /** Compte e-mail, sans suppression, déconnexion ni changement en cours. Lit le disque. */
    private val isAccountOpen: () -> Boolean,
) {
    /**
     * Relit les menus en attendant [limit] au plus. [RecipeStartReading.Closed] si le compte a été quitté depuis que
     * [marker] a été pris.
     */
    suspend fun read(
        limit: Duration,
        marker: String,
    ): RecipeStartReading =
        withContext(Dispatchers.IO) {
            if (!isCurrent(marker)) return@withContext RecipeStartReading.Closed
            val fresh = withTimeoutOrNull(limit) { fetch() }
            val reading = fresh ?: RecipeStartReading.NoAnswer(storedAccount())
            if (isCurrent(marker)) reading else RecipeStartReading.Closed
        }

    /** Témoin à prendre avant une lecture, puis à vérifier avant d'en suivre la réponse. */
    fun marker(): String = cache.purgeMarker()

    fun isCurrent(marker: String): Boolean = !cache.wasPurged(marker) && isAccountOpen()

    private suspend fun fetch(): RecipeStartReading.Fresh? =
        try {
            val account = gateway.currentAccountId().toString()
            val snapshot = gateway.menusRequest("snapshot", buildJsonObject {})
            // Une réponse sans plats lisibles n'est pas un calendrier vide : elle retirerait tous les rappels.
            if ("entries" !in snapshot) {
                null
            } else {
                RecipeStartReading.Fresh(account, snapshot.rows("entries").mapNotNull { RecipeStart.Entry.of(it) })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RemoteError) {
            Log.i(LOG, "Menus non relus : ${e.javaClass.simpleName}")
            null
        }

    private suspend fun storedAccount(): String? =
        try {
            gateway.storedSessionAccount()?.accountId?.toString()
        } catch (e: RemoteError) {
            Log.i(LOG, "Compte de la session non lu : ${e.javaClass.simpleName}")
            null
        }

    private companion object {
        const val LOG = "RecipeStart"
    }
}
