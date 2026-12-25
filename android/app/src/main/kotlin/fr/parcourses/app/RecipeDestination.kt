package fr.parcourses.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Destination d'une notification locale de recette, contrat commun avec iOS (`docs/design/235-recettes-favorites.md`) :
 * le compte, le calendrier et le plat (ou le favori), la révision, la source et, facultative, l'étape (base zéro).
 * Portée par l'intention sous [KEY], en JSON.
 */
internal data class RecipeDestination(
    val accountId: String,
    val calendarId: String? = null,
    val entryId: String? = null,
    val favoriteId: String? = null,
    val revision: Long? = null,
    /** [FAVORITE_REMINDER] (#235), [STEP_TIMER] (#243), [START_REMINDER] (#230). */
    val source: String,
    /** Étape à montrer, seulement si la révision n'a pas changé. */
    val stepIndex: Int? = null,
) {
    fun toJson(): String =
        buildJsonObject {
            put("kind", KIND)
            put("accountId", accountId)
            put("source", source)
            calendarId?.let { put("calendarId", it) }
            entryId?.let { put("entryId", it) }
            favoriteId?.let { put("favoriteId", it) }
            revision?.let { put("revision", it) }
            stepIndex?.let { put("stepIndex", it) }
        }.toString()

    /**
     * Ouvre l'app sur cette destination. [address] est propre à la notification : sans elle, deux notifications
     * partageraient la même intention. Mêmes drapeaux que les liens relayés (`AppLinkIntents.relayed`) : l'activité
     * ouverte reçoit la destination par `onNewIntent`, sans seconde instance.
     */
    fun openIntent(
        context: Context,
        address: Uri,
    ): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .setData(address)
                .putExtra(KEY, toJson())
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    companion object {
        const val KEY = "destination"
        const val STEP_TIMER = "step_timer"
        const val FAVORITE_REMINDER = "favorite_reminder"
        const val START_REMINDER = "start_reminder"
        private const val KIND = "recipe"

        /** `null` si [text] ne désigne pas une recette lisible. */
        fun fromJson(text: String?): RecipeDestination? =
            runCatching { Json.parseToJsonElement(text.orEmpty()) as JsonObject }
                .getOrNull()
                ?.takeIf { it.text("kind") == KIND && it.text("source").isNotEmpty() }
                ?.let { json ->
                    json.id("accountId")?.let { account ->
                        RecipeDestination(
                            accountId = account,
                            calendarId = json.id("calendarId"),
                            entryId = json.id("entryId"),
                            favoriteId = json.id("favoriteId"),
                            revision = json.text("revision").toLongOrNull(),
                            source = json.text("source"),
                            stepIndex = json.text("stepIndex").toIntOrNull()?.takeIf { it >= 0 },
                        )
                    }
                }?.takeIf { it.entryId != null || it.favoriteId != null }

        private fun JsonObject.id(key: String) = text(key).takeIf { runCatching { UUID.fromString(it) }.isSuccess }

        /**
         * Destination de la notification touchée. Une intention rejouée depuis les apps récentes n'est jamais suivie
         * une seconde fois ; une notification d'une version antérieure n'en porte pas.
         */
        fun of(intent: Intent?): RecipeDestination? =
            intent
                ?.takeIf { it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }
                ?.let { fromJson(it.getStringExtra(KEY)) }
    }
}

/** Étape à montrer dans la recette ouverte depuis une notification (#243), une seule fois. */
internal data class RecipeStepTarget(
    val recipeId: String,
    val revision: Long,
    val stepIndex: Int,
) {
    /** L'étape dans la recette actuelle ; `null` si elle a changé depuis : son numéro ne désigne plus la même étape. */
    fun step(recipe: RecipeView): Int? =
        stepIndex.takeIf { recipe.entryId == recipeId && recipe.revision == revision && it in recipe.steps.indices }

    companion object {
        /** `null` : la notification ne vise pas d'étape, ou ne dit pas pour quelle révision elle vaut. */
        fun of(
            destination: RecipeDestination,
            recipeId: String,
        ): RecipeStepTarget? =
            destination.revision?.let { revision ->
                destination.stepIndex?.let { RecipeStepTarget(recipeId, revision, it) }
            }
    }
}

/** Ce que fait l'app d'une notification de recette touchée, décidé sur l'instantané des menus. */
internal sealed interface RecipeDestinationOutcome {
    data class OpenEntry(
        val entryId: String,
    ) : RecipeDestinationOutcome

    /** Copie favorite (#235), ouverte dans le carnet. */
    data class OpenFavorite(
        val favoriteId: String,
    ) : RecipeDestinationOutcome

    /** Autre compte, session perdue ou plat retiré : retour aux menus, avec un message. */
    data object Unavailable : RecipeDestinationOutcome

    /** Pas sur l'appareil, et le serveur n'a pas répondu : rien ne dit que la recette a disparu. */
    data object NotLoaded : RecipeDestinationOutcome

    companion object {
        /**
         * [accountId] : compte des menus affichés, vide s'il est inconnu. [isFresh] : l'instantané vient d'être relu
         * sur le serveur ; sinon, une absence ne prouve rien.
         */
        fun resolve(
            destination: RecipeDestination,
            accountId: String,
            entryIds: Set<String>,
            favoriteIds: Set<String>,
            isFresh: Boolean,
            sessionLost: Boolean = false,
        ): RecipeDestinationOutcome {
            val missing = if (isFresh) Unavailable else NotLoaded
            return when {
                sessionLost -> Unavailable
                accountId.isEmpty() -> missing
                !destination.accountId.equals(accountId, ignoreCase = true) -> Unavailable
                destination.entryId in entryIds -> OpenEntry(destination.entryId.orEmpty())
                destination.favoriteId in favoriteIds -> OpenFavorite(destination.favoriteId.orEmpty())
                else -> missing
            }
        }
    }
}

/**
 * Notification de recette touchée, en attente d'être ouverte : une seule fois, une fois les menus relus (lancement à
 * froid compris). Posée par [MainActivity], consommée par [RecipeNotificationHost].
 */
internal class RecipeNotificationRouter {
    private val waiting = MutableStateFlow<RecipeDestination?>(null)
    val pending: StateFlow<RecipeDestination?> = waiting.asStateFlow()

    /** Widget des minuteurs touché, vide (#308) : Menus à ouvrir dès que la racine est prête. */
    val opensMenus = MutableStateFlow(false)

    fun receive(destination: RecipeDestination) {
        waiting.value = destination
    }

    /** [destination] est traitée ; une autre, touchée entre-temps, reste en attente. */
    fun consume(destination: RecipeDestination) {
        waiting.compareAndSet(destination, null)
    }
}
