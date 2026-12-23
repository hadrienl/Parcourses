package fr.parcourses.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.TicketDimens

/**
 * Suit la fin de la recette [id] pour le rappel : programmé quand sa dernière étape est cochée, retiré si la
 * préparation reprend ou si la recette change. Rend vrai si elle s'est terminée sous les yeux de la personne.
 */
@Composable
internal fun rememberFinish(
    id: String,
    finished: Boolean,
    favorite: RecipeFavoriteControl,
): Boolean {
    var known by remember(id) { mutableStateOf(finished) }
    // Gardé à la rotation, avec la question du rappel.
    var here by rememberSaveable(id) { mutableStateOf(false) }
    val control by rememberUpdatedState(favorite)
    LaunchedEffect(id, finished) {
        if (finished == known) return@LaunchedEffect
        known = finished
        here = finished
        control.onFinished(finished)
    }
    return here
}

/** Cœur de la barre de la recette : vide ou plein, état lu par TalkBack. */
@Composable
internal fun RecipeFavoriteButton(favorite: RecipeFavoriteControl) {
    val label = stringResource(R.string.recipe_favorite)
    val state = stringResource(if (favorite.isFavorite) R.string.recipe_favorite_on else R.string.recipe_favorite_off)
    val hint = stringResource(if (favorite.isFavorite) R.string.recipe_favorite_drop else R.string.recipe_favorite_keep)
    val view = LocalView.current
    IconButton(
        onClick = { favorite.toggle(view) },
        enabled = !favorite.busy,
        modifier =
            Modifier
                .testTag(TAG_RECIPE_FAVORITE)
                .semantics {
                    contentDescription = label
                    stateDescription = state
                    if (!favorite.busy) onClick(hint) { favorite.toggle(view).let { true } }
                },
    ) {
        Icon(
            if (favorite.isFavorite) KitchenIcons.favorite else KitchenIcons.favoriteOff,
            contentDescription = null,
            tint = if (favorite.isFavorite) Kitchen.colors.accent else Kitchen.colors.ink,
        )
    }
}

/**
 * Fin de recette : « C'était bon ? » ajoute aux favoris ; une fois ajoutée, un simple état, pour qu'aucun appui ne la
 * retire par mégarde (le cœur de la barre reste l'action).
 */
@Composable
internal fun RecipeFinishedFavorite(favorite: RecipeFavoriteControl) {
    if (!favorite.isFavorite) {
        val view = LocalView.current
        KitchenButton(
            stringResource(R.string.recipe_favorite_ask),
            onClick = { favorite.toggle(view) },
            kind = KitchenButtonKind.Tonal,
            icon = KitchenIcons.favoriteOff,
            enabled = !favorite.busy,
            onClickLabel = stringResource(R.string.recipe_favorite_keep),
            modifier = Modifier.fillMaxWidth().testTag(TAG_RECIPE_FINISHED_FAVORITE),
        )
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TicketDimens.touchMin)
            .testTag(TAG_RECIPE_FINISHED_FAVORITE)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(KitchenIcons.favorite, null, Modifier.size(20.dp), tint = Kitchen.colors.accent)
        Text(stringResource(R.string.recipe_favorite_done), style = Kitchen.Type.meta, color = Kitchen.colors.ink)
    }
}

/** Réglage « Rappel après une recette », dans Compte → Réglages ; propre à l'appareil. */
@Composable
internal fun RecipeFavoriteReminderSetting() {
    val context = LocalContext.current
    val reminders = remember(context) { RecipeFavoriteReminders(context) }
    var enabled by remember(reminders) { mutableStateOf(reminders.enabled) }
    Column(
        Modifier
            .fillMaxWidth()
            .toggleable(enabled, role = Role.Switch) {
                enabled = it
                reminders.setEnabled(it)
            }.testTag(TAG_REMINDER_SETTING)
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = TicketDimens.touchMin),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.recipe_favorite_reminder),
                style = MaterialTheme.typography.bodyLarge,
                color = Kitchen.colors.ink,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = enabled,
                onCheckedChange = null,
                colors =
                    SwitchDefaults.colors(
                        checkedTrackColor = Kitchen.colors.accent,
                        checkedThumbColor = Kitchen.colors.onAccent,
                    ),
            )
        }
        Text(
            stringResource(R.string.recipe_favorite_reminder_text),
            style = MaterialTheme.typography.bodySmall,
            color = Kitchen.colors.inkMuted,
        )
    }
}

internal const val TAG_RECIPE_FAVORITE = "recipe.favorite"
internal const val TAG_RECIPE_FINISHED_FAVORITE = "recipe.finished.favorite"
internal const val TAG_RECIPE_FAVORITE_REMOVE = "recipe.favorite.remove"
internal const val TAG_REMINDER_SETTING = "settings.recipeFavoriteReminder"
