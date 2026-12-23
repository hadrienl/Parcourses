package fr.parcourses.feature.lists

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fr.parcourses.core.model.MenuFavorite

private const val BOOK_SIGNED_OUT =
    "Connectez-vous avec votre adresse e-mail : les recettes de vos menus se rangeront ici d'elles-mêmes."

/** Sans grille : compte à connecter, ou menus en cours de lecture. */
@Composable
internal fun WaitingBook(
    menus: MenusUi,
    chrome: RootChrome,
    header: @Composable () -> Unit,
) {
    if (menus.signedOut) {
        MenusSignedOut(BOOK_SIGNED_OUT, chrome.account)
    } else {
        header()
        if (menus.error == null) MenusLoading()
    }
}

/** Recettes à montrer selon le filtre ou la recherche ; [isEmpty] : le calendrier n'a aucune recette. */
internal class RecipeBookContents(
    val favorites: List<MenuFavorite>,
    val dishes: List<RecipeBookItem>,
    val thisWeek: Int,
    val isEmpty: Boolean,
)

@Composable
internal fun rememberBookContents(
    menus: MenusUi,
    query: String,
    filter: RecipeBookFilter,
    searching: Boolean,
): RecipeBookContents {
    val all =
        remember(menus.snapshot, menus.calendarId, menus.cooked, menus.today) {
            val entries = menus.snapshot.entries.filter { it.calendarId == menus.calendarId }
            RecipeBookIndex.items(entries, menus.cooked, menus.today)
        }
    val thisWeek = remember(all) { RecipeBookIndex.filter(all, RecipeBookFilter.ThisWeek, menus.today).size }
    val favorites = menus.snapshot.favorites
    return remember(all, favorites, query, filter) {
        when {
            searching -> {
                val found = RecipeFavoriteText.search(favorites, query)
                RecipeBookContents(found, RecipeBookIndex.search(all, query), thisWeek, all.isEmpty())
            }

            filter == RecipeBookFilter.Favorites -> {
                RecipeBookContents(favorites, emptyList(), thisWeek, all.isEmpty())
            }

            else -> {
                val dishes = RecipeBookIndex.filter(all, filter, menus.today)
                RecipeBookContents(emptyList(), dishes, thisWeek, all.isEmpty())
            }
        }
    }
}
