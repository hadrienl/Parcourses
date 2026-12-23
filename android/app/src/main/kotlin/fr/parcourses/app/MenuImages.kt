package fr.parcourses.app

import android.content.SharedPreferences
import fr.parcourses.core.designsystem.MenuImageCache
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuImage
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.feature.shopping.recipes.ListRecipes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.LocalDate
import kotlin.uuid.Uuid

// Photos privées des recettes (#182) : lecture dans le JSON des menus, accès et préchargement.

/** Dossier du cache des photos des recettes, sous `filesDir` ; ni sauvegardé, ni transféré (`BackupRulesTest`). */
internal const val MENU_IMAGES_DIR = "menu-images"

/** Jours préchargés à partir d'aujourd'hui, comme sur iOS. */
private const val PREFETCH_DAYS = 14L

/** Photo `image` d'une recette, d'un ingrédient ou d'une étape ; `null` sans photo (v1) ou si elle est illisible. */
internal fun JsonObject.menuImage(): MenuImage? =
    (get("image") as? JsonObject)
        ?.let {
            MenuImage(
                identifier = it.text("identifier"),
                width = it.text("width").toIntOrNull() ?: 0,
                height = it.text("height").toIntOrNull() ?: 0,
                creditText = it.text("creditText"),
                caption = it.text("caption").ifBlank { null },
            )
        }?.takeIf { it.hash != null }

/** Toutes les photos d'une recette : plat, ingrédients, étapes. */
internal fun JsonObject.recipeImages(): List<MenuImage> =
    listOfNotNull(menuImage()) +
        (rows("recipeIngredient") + rows("recipeInstructions")).mapNotNull { it.menuImage() }

private fun List<JsonObject>.hashes(): Set<String> = flatMap { it.recipeImages() }.mapNotNull { it.hash }.toSet()

/** Recettes des plats et des favoris (#235) : une copie garde ses photos même si son plat a quitté le calendrier. */
private fun JsonObject.keptRecipes() = (rows("entries") + rows("favorites")).mapNotNull { it["recipe"] as? JsonObject }

/** Octets d'une photo pour [MenuImageCache] ; `null` si le serveur la refuse à ce compte. */
internal suspend fun RemoteGateway.menuImageOrNull(
    path: String,
    account: String,
): ByteArray? =
    try {
        menuImageData(path, Uuid.parse(account))
    } catch (_: RemoteError.Forbidden) {
        null
    }

/**
 * Relie [cache] aux recettes que ce compte peut lire : l'instantané des menus ([menus], clé = compte) et les recettes
 * des listes ([listRecipes], `<compte>/<liste>.json`). Une photo qui n'est dans aucune des deux est effacée.
 */
internal class MenuImageAccess(
    val cache: MenuImageCache,
    private val menus: SharedPreferences,
    private val listRecipes: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val reconciling = Mutex()

    /** Compte des menus : il remplace tout autre compte ouvert. */
    suspend fun activate(account: String) =
        withContext(NonCancellable) {
            if (cache.activate(account)) reconcile(account)
        }

    /** Menus reçus, sur le point de s'afficher : leurs photos sont gardées dès leur téléchargement. */
    suspend fun expect(
        account: String,
        snapshot: JsonObject,
    ) = cache.expect(account, withContext(io) { snapshot.keptRecipes().hashes() })

    /**
     * Lecture puis effacement d'un seul tenant : les menus et une liste, relus ensemble, ne se croisent pas.
     * Menée au bout même si l'écran se ferme : l'instantané, déjà enregistré, ne la redemanderait pas.
     */
    suspend fun reconcile(account: String) =
        withContext(NonCancellable) {
            reconciling.withLock { cache.reconcile(account, withContext(io) { readable(account) }) }
        }

    /** Plats des quatorze jours à venir. */
    fun prefetch(
        entries: List<MenuEntry>,
        today: LocalDate = LocalDate.now(),
    ) {
        val days = today.toString()..<today.plusDays(PREFETCH_DAYS).toString()
        cache.prefetch("menus", entries.filter { it.date in days }.flatMap { it.recipe.images })
    }

    /**
     * Cache des recettes de listes lu ou changé pour [account] ; [loaded] : recettes à précharger. Les menus ont la
     * main sur le compte ouvert : une liste n'en ouvre un que s'il n'y en a pas (reprise directe du mode courses).
     */
    suspend fun listRecipesChanged(
        account: String,
        loaded: ListRecipes?,
    ) {
        if (loaded != null) cache.activate(account, replaces = false)
        reconcile(account)
        loaded?.let { list ->
            cache.prefetch("list:${list.listId}", list.recipes.flatMap { it.recipe.recipeImages() })
        }
    }

    private fun readable(account: String): Set<String> {
        val snapshot = menus.getString(account, null)?.let(::parse)
        val lists = File(listRecipes, account).listFiles().orEmpty().filter { it.extension == "json" }
        val recipes =
            lists.flatMap { file ->
                val list = runCatching { file.readText() }.getOrNull()?.let(::parse)
                list?.rows("recipes").orEmpty().mapNotNull { it["recipe"] as? JsonObject }
            }
        return (snapshot?.keptRecipes().orEmpty() + recipes).hashes()
    }

    private fun parse(text: String) = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
}
