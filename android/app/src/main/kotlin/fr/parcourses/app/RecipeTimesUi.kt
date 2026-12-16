package fr.parcourses.app

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.model.RecipeDuration
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes

// Affichage des temps d'une recette et du rappel « à lancer la veille » (#225).

internal const val TAG_RECIPE_TIMES = "recipe_times"
internal const val TAG_RECIPE_START_BANNER = "recipe_start_banner"

/** Puce de temps : texte affiché, texte lu par TalkBack, mise en avant (total). */
internal data class TimeChip(
    val text: String,
    val spoken: String,
    val emphasized: Boolean = false,
)

/**
 * Puces de la fiche : « À table en 1 h 05 » en tête, puis « Prép. 20 min », « Cuisson 30 min » ou « Sans cuisson »,
 * « Attente 15 min » s'il y en a une, et « À lancer la veille » à partir de 8 h. Vide sans aucun temps.
 */
internal fun RecipeTimes.chips(): List<TimeChip> =
    buildList {
        totalMinutes?.let {
            add(TimeChip("À table en ${RecipeDuration.text(it)}", "À table en ${RecipeDuration.spoken(it)}", true))
        }
        prepMinutes?.let {
            add(TimeChip("Prép. ${RecipeDuration.text(it)}", "Préparation ${RecipeDuration.spoken(it)}"))
        }
        cookMinutes?.let {
            if (it == 0) {
                add(TimeChip("Sans cuisson", "Sans cuisson"))
            } else {
                add(TimeChip("Cuisson ${RecipeDuration.text(it)}", "Cuisson ${RecipeDuration.spoken(it)}"))
            }
        }
        waitMinutes?.let {
            add(TimeChip("Attente ${RecipeDuration.text(it)}", "Attente ${RecipeDuration.spoken(it)}"))
        }
        startDaysBefore?.let { add(TimeChip(RecipeStart.startLabel(it), RecipeStart.startLabel(it), true)) }
    }

/** Ligne d'un plat dans le calendrier : « À table en 1 h 05 · À lancer la veille » ; `null` sans temps. */
internal fun RecipeTimes.summary(): String? =
    listOfNotNull(
        totalMinutes?.let { "À table en ${RecipeDuration.text(it)}" },
        startDaysBefore?.let(RecipeStart::startLabel),
    ).joinToString(" · ").ifEmpty { null }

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

/** Bandeau des plats à lancer aujourd'hui, en tête du calendrier ; un appui ouvre la recette. */
@Composable
internal fun RecipeStartBanner(
    notices: List<RecipeStart.Notice>,
    open: (String) -> Unit,
) {
    if (notices.isEmpty()) return
    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            ),
        modifier = Modifier.fillMaxWidth().testTag(TAG_RECIPE_START_BANNER),
    ) {
        Column(Modifier.padding(TicketDimens.spaceM)) {
            Text(
                stringResource(R.string.recipe_start_banner_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            notices.forEach { notice ->
                TextButton(onClick = { open(notice.entryId) }, modifier = Modifier.fillMaxWidth()) {
                    Text(notice.banner, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Préférences du rappel, hors du cache des menus : la question n'est posée qu'une fois par installation. */
private fun Context.startPreferences() = getSharedPreferences("recipe_start", Context.MODE_PRIVATE)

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
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val alreadySettled = RecipeStartReminders.permitted(context) || prefs.getBoolean(askedKey, false)
    if (!visible || !pending || alreadySettled) return

    fun answered() {
        prefs.edit { putBoolean(askedKey, true) }
        visible = false
    }
    AlertDialog(
        onDismissRequest = ::answered,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(explanation)) },
        confirmButton = {
            TextButton(onClick = {
                answered()
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }) { Text(stringResource(R.string.recipe_start_permission_allow)) }
        },
        dismissButton = {
            TextButton(onClick = ::answered) { Text(stringResource(R.string.recipe_start_permission_later)) }
        },
    )
}

private const val ASKED = "permissionAsked"
