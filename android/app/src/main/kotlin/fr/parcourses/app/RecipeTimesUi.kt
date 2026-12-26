package fr.parcourses.app

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.model.chips

// Affichage des temps d'une recette et du rappel « à lancer la veille » (#225).

internal const val TAG_RECIPE_TIMES = "recipe_times"

@Composable
internal fun RecipeTimeChips(
    times: RecipeTimes,
    modifier: Modifier = Modifier,
) {
    val chips = times.chips()
    if (chips.isEmpty()) return
    FlowRow(
        modifier.testTag(TAG_RECIPE_TIMES).padding(top = TicketDimens.spaceXs),
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        chips.forEach { chip ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color =
                    if (chip.emphasized) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                contentColor =
                    if (chip.emphasized) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                modifier = Modifier.clearAndSetSemantics { contentDescription = chip.spoken },
            ) {
                Text(
                    chip.text,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Préférences du rappel, hors du cache des menus : la question n'est posée qu'une fois par installation. */
internal fun Context.startPreferences() = getSharedPreferences("recipe_start", Context.MODE_PRIVATE)

/**
 * Explication puis demande de `POST_NOTIFICATIONS` (API 33+), **une seule fois**, la première fois qu'un plat à
 * lancer d'avance est encore à venir ([pending]). « Pas maintenant » comme un refus ne changent rien d'autre : le
 * bandeau et la puce restent, seule la notification manque. Les minuteurs (#229) posent leur propre question, sous la
 * clé [askedKey] : « Pas maintenant » pour la veille ne les rend pas muets sans rien dire.
 */
@Composable
internal fun RecipeStartPermissionPrompt(
    pending: Boolean,
    title: Int = R.string.recipe_start_permission_title,
    explanation: Int = R.string.recipe_start_permission_text,
    askedKey: String = ASKED,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val prefs = context.startPreferences()
    var visible by rememberSaveable { mutableStateOf(true) }
    // Demande du système à l'écran : aucune autre question ne s'ouvre derrière elle (#308).
    var requesting by rememberSaveable { mutableStateOf(false) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { requesting = false }
    val alreadySettled = RecipeStartReminders.permitted(context) || prefs.getBoolean(askedKey, false)
    // Réponse perdue : au retour dans l'app, plus aucune demande du système n'est à l'écran.
    LifecycleResumeEffect(Unit) {
        requesting = false
        onPauseOrDispose {}
    }
    val asking = visible && pending && !alreadySettled
    if (!hasPromptTurn(wanted = asking || requesting, yields = askedKey == ASKED) || !asking) return

    fun answered() {
        prefs.edit { putBoolean(askedKey, true) }
        visible = false
    }
    MarketModal {
        AlertDialog(
            onDismissRequest = ::answered,
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(explanation)) },
            confirmButton = {
                TextButton(onClick = {
                    answered()
                    requesting = true
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text(stringResource(R.string.recipe_start_permission_allow)) }
            },
            dismissButton = {
                TextButton(onClick = ::answered) { Text(stringResource(R.string.recipe_start_permission_later)) }
            },
        )
    }
}

/**
 * Rappel après une recette (#235) : demandé quand elle se termine, et jamais après une réponse à l'une des autres
 * questions sur les notifications. L'autorisation est la même : l'avoir refusée vaut pour ce rappel.
 */
@Composable
internal fun RecipeFavoritePermissionPrompt(pending: Boolean) {
    val prefs = LocalContext.current.startPreferences()
    RecipeStartPermissionPrompt(
        pending = pending && !prefs.getBoolean(ASKED, false) && !prefs.getBoolean(TIMER_ASKED, false),
        title = R.string.recipe_favorite_permission_title,
        explanation = R.string.recipe_favorite_permission_text,
        askedKey = "favoritePermissionAsked",
    )
}

private const val ASKED = "permissionAsked"
