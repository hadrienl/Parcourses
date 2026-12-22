package fr.parcourses.feature.shopping.recipes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File

/** Résultat d'un rafraîchissement. */
sealed interface ListRecipesRefresh {
    data class Loaded(
        val listRecipes: ListRecipes,
    ) : ListRecipesRefresh

    /** `42501 list_access_denied` : la liste n'est plus lisible, son cache est effacé. */
    data object AccessDenied : ListRecipesRefresh

    /** Hors connexion ou erreur du serveur : le cache reste tel quel. */
    data object Failed : ListRecipesRefresh
}

/**
 * Cache des recettes d'une liste (#181, conception §4.2) : un fichier JSON par compte et par liste, sous [root]
 * (`filesDir/list-recipes/<compte>/<liste>.json`). Purgé avec le cache des menus à la déconnexion et à la suppression
 * du compte ([purge]). Rien n'est écrit au serveur.
 *
 * [account] : identifiant du compte courant, `null` sans session (aucune lecture ni écriture). [fetch] : appel de
 * `menus_execute('list_recipes', {list_id})`. [isAccessDenied] : reconnaît le refus `42501`. [listFromBatch] : le cache
 * des menus **de ce compte** rattache la liste à un lot, pour l'entrée « Recettes indisponibles » hors connexion.
 *
 * Le compte est lu une fois par opération : une réponse arrivée après une déconnexion ou un changement de compte
 * n'est jamais écrite (elle irait sinon dans le dossier du compte suivant, après la purge).
 */
@Suppress("TooManyFunctions") // Un seul cache : chaque lecture et chaque effacement passe par le même compte.
class ListRecipesStore(
    private val root: File,
    private val account: suspend () -> String?,
    private val fetch: suspend (listId: String) -> JsonObject,
    private val isAccessDenied: (Throwable) -> Boolean = { false },
    private val listFromBatch: (account: String, listId: String) -> Boolean = { _, _ -> false },
    /** Cache d'un compte lu ([loaded]), remplacé ([loaded]) ou réduit (`null`) : ses photos suivent (#182). */
    private val onChange: suspend (account: String, loaded: ListRecipes?) -> Unit = { _, _ -> },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Réponse en cache pour [listId] ; `null` si elle n'a jamais été chargée sur cet appareil (ou illisible). */
    suspend fun load(listId: String): ListRecipes? =
        currentAccount()?.let { id ->
            withContext(io) {
                file(id, listId)?.takeIf { it.exists() }?.let { file ->
                    runCatching { ListRecipesJson.decodeFromString(ListRecipes.serializer(), file.readText()) }
                        .getOrNull()
                }
            }?.also { onChange(id, it) }
        }

    /** Relit le serveur et remplace le cache ; en cas d'échec, le cache reste. */
    suspend fun refresh(listId: String): ListRecipesRefresh =
        currentAccount()?.let { owner -> refresh(listId, owner) } ?: ListRecipesRefresh.Failed

    @Suppress("TooGenericExceptionCaught") // Toute erreur du réseau ou du décodage garde le cache.
    private suspend fun refresh(
        listId: String,
        owner: String,
    ): ListRecipesRefresh {
        val response =
            try {
                fetch(listId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val denied = isAccessDenied(e)
                if (denied) {
                    withContext(io) { file(owner, listId)?.delete() }
                    onChange(owner, null)
                }
                return if (denied) ListRecipesRefresh.AccessDenied else ListRecipesRefresh.Failed
            }
        val decoded =
            runCatching { ListRecipesJson.decodeFromJsonElement(ListRecipes.serializer(), response) }.getOrNull()
        // Compte changé pendant la requête : rien n'est écrit, la réponse n'est pas rendue.
        val kept = decoded?.takeIf { currentAccount() == owner }
        return kept
            ?.also {
                write(owner, listId, it)
                onChange(owner, it)
            }?.let(ListRecipesRefresh::Loaded) ?: ListRecipesRefresh.Failed
    }

    private suspend fun write(
        owner: String,
        listId: String,
        decoded: ListRecipes,
    ) {
        withContext(io) {
            file(owner, listId)?.let { file ->
                file.parentFile?.mkdirs()
                // Écriture atomique : un fichier à moitié écrit ne serait pas relu.
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(ListRecipesJson.encodeToString(ListRecipes.serializer(), decoded))
                if (!tmp.renameTo(file)) tmp.delete()
            }
        }
    }

    /** Lu hors du fil principal : le cache des menus est un JSON à analyser. */
    suspend fun listFromBatch(listId: String): Boolean {
        val id = currentAccount() ?: return false
        return withContext(io) { runCatching { listFromBatch.invoke(id, listId) }.getOrDefault(false) }
    }

    /**
     * Efface le cache d'une liste, quel que soit le compte (reprise d'identifiants : le compte a pu changer
     * entre-temps, l'ancien dossier ne serait sinon jamais nettoyé avant la purge).
     */
    suspend fun forgetEverywhere(listId: String) {
        if (!listId.isSafeName()) return
        deleteAll { it.name == "$listId.json" }
    }

    /** Ne garde que le cache des listes encore sur l'appareil, tous comptes confondus (liste supprimée ou quittée). */
    suspend fun prune(keeping: Set<String>) {
        deleteAll { it.name.removeSuffix(".json") !in keeping }
    }

    private suspend fun deleteAll(obsolete: (File) -> Boolean) {
        val deleted =
            withContext(io) {
                val files = root.listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() }
                files.filter(obsolete).count { it.delete() }
            }
        if (deleted > 0) currentAccount()?.let { onChange(it, null) }
    }

    /** Efface tout le cache, tous comptes confondus (déconnexion, suppression du compte). */
    fun purge(): Boolean = !root.exists() || root.deleteRecursively()

    private suspend fun currentAccount(): String? = account()?.takeIf { it.isSafeName() }

    private fun file(
        owner: String,
        listId: String,
    ): File? = if (listId.isSafeName()) File(File(root, owner), "$listId.json") else null

    // Identifiants : des UUID ; tout autre nom (séparateur, « .. ») est refusé.
    private fun String.isSafeName() = isNotEmpty() && all { it.isLetterOrDigit() || it == '-' }
}
