package fr.parcourses.app

import android.view.View
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.model.MenuFavorite
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * Cœur de la recette ouverte, plat du calendrier ou copie. Tenu au-dessus de la feuille : retirer la copie ouverte
 * ferme la feuille, sans perdre la suite. [removing] : copie dont le retrait est à confirmer.
 */
internal class RecipeFavoriteHeart(
    private val menus: MenusState,
    removing: MutableState<String?>,
    private val change: (String, View?) -> Unit,
) {
    var removing by removing

    fun control(id: String) =
        RecipeFavoriteControl(
            isFavorite = menus.isFavorite(id),
            busy = menus.favoriteBusy || menus.busy,
            reminds = menus.remindsFavorite(id),
            toggle = { view -> if (menus.isFavoriteCopy(id)) removing = id else change(id, view) },
            onFinished = { menus.recipeFinished(id, it) },
        )

    fun remove(copy: String) {
        removing = null
        // La feuille se ferme avec la copie : l'annonce passe par l'écran du dessous.
        change(copy, null)
    }
}

@Composable
internal fun rememberFavoriteHeart(menus: MenusState): RecipeFavoriteHeart {
    val scope = rememberCoroutineScope()
    val under = LocalView.current
    val haptics = LocalHapticFeedback.current
    val removing = rememberSaveable { mutableStateOf<String?>(null) }
    val added = stringResource(R.string.recipe_favorite_added)
    val removed = stringResource(R.string.recipe_favorite_removed)
    return RecipeFavoriteHeart(menus, removing) { recipe, view ->
        if (!menus.favoriteBusy && !menus.busy) {
            val adds = !menus.isFavorite(recipe)
            // Sans attendre : un second appui dans le même instant trouve déjà le cœur occupé.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                menus.toggleFavorite(recipe) { outcome ->
                    if (outcome == RecipeFavoriteOutcome.Done) {
                        haptics.performHapticFeedback(
                            if (adds) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
                        )
                        (view ?: under).announce(if (adds) added else removed)
                    }
                }
            }
        }
    }
}

/**
 * Confirmation du retrait de la copie ouverte [id], et échec du dernier appui. À composer après la feuille : chaque
 * dialogue est une fenêtre, et après une rotation la dernière composée couvre les autres.
 */
@Composable
internal fun RecipeFavoriteDialogs(
    heart: RecipeFavoriteHeart,
    menus: MenusState,
    id: String?,
) {
    heart.removing?.takeIf { it == id }?.let { copy ->
        RecipeFavoriteRemovalDialog(onRemove = { heart.remove(copy) }, onCancel = { heart.removing = null })
    }
    menus.favoriteFailure?.let { RecipeFavoriteFailureDialog(it) { menus.favoriteFailure = null } }
}

/** Retirer la copie ouverte depuis « Favoris » la supprime : confirmation d'abord. */
@Composable
private fun RecipeFavoriteRemovalDialog(
    onRemove: () -> Unit,
    onCancel: () -> Unit,
) = KitchenTheme {
    MarketModal {
        AlertDialog(
            onDismissRequest = onCancel,
            // Le rouge y reste lisible (4,5:1), pas sur le fond par défaut des dialogues (#285).
            containerColor = Ticket.colors.paper,
            title = { Text(stringResource(R.string.recipe_favorite_remove_title)) },
            text = { Text(stringResource(R.string.recipe_favorite_remove_text)) },
            confirmButton = {
                TextButton(onClick = onRemove, modifier = Modifier.testTag(TAG_RECIPE_FAVORITE_REMOVE)) {
                    Text(stringResource(R.string.recipe_favorite_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.recipe_undo)) } },
        )
    }
}

@Composable
private fun RecipeFavoriteFailureDialog(
    outcome: RecipeFavoriteOutcome,
    onClose: () -> Unit,
) = KitchenTheme {
    val title =
        if (outcome == RecipeFavoriteOutcome.RemoveFailed) {
            R.string.recipe_favorite_remove_failed
        } else {
            R.string.recipe_favorite_add_failed
        }
    val text =
        if (outcome == RecipeFavoriteOutcome.LimitReached) {
            stringResource(R.string.recipe_favorite_limit, MenuFavorite.LIMIT)
        } else {
            stringResource(R.string.check_connection)
        }
    MarketModal {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(title)) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = onClose) { Text(stringResource(R.string.recipe_timer_stopped_ok)) }
            },
        )
    }
}
