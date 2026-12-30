package fr.parcourses.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization

/** Nom proposé pour un nouveau calendrier. */
internal const val DEFAULT_CALENDAR_NAME = "Menus du foyer"

/**
 * Premier calendrier, nommé là où un agent en demande un (#396) : approbation d'une connexion et jeton personnel. Mêmes
 * règles et mêmes textes que `FirstCalendar` sur iOS.
 */
internal class FirstCalendar {
    var name by mutableStateOf(DEFAULT_CALENDAR_NAME)

    /** Écriture permise à l'agent sur le calendrier à créer : cochée d'avance, pas celle d'un calendrier existant. */
    var writable by mutableStateOf(true)

    /** Nom envoyé, tant que le calendrier créé n'est ni trouvé ni coché. */
    var sent: String? = null

    val cleanName get() = name.trim()

    /** Calendrier créé ici, retrouvé par une relecture : le droit choisi lui revient, jamais à un autre calendrier. */
    fun writes(
        found: String,
        isOwner: Boolean,
    ) = writable && isOwner && found == sent

    /** Ce qui empêche de créer, écrit sous le champ. */
    val problem: String?
        get() =
            when {
                cleanName.isEmpty() -> NAME_NEEDED
                cleanName.codePointCount(0, cleanName.length) > NAME_LIMIT -> NAME_TOO_LONG
                else -> null
            }

    companion object {
        /** Limite du serveur (`menus.calendars.name`), en points de code comme `char_length`. */
        const val NAME_LIMIT = 100
        const val PROMPT = "Donnez un nom à votre premier calendrier."
        const val NAME_NEEDED = "Donnez un nom au calendrier pour continuer."
        const val NAME_TOO_LONG = "Ce nom est trop long : 100 caractères au plus."
        const val UNREAD = "Calendriers indisponibles. Vérifiez la connexion et utilisez un compte e-mail."
        const val FAILURE = "Le calendrier n’a pas pu être créé. Vérifiez la connexion, puis réessayez."
        const val UNSURE = "Le calendrier a peut-être été créé. Relisez vos calendriers avant de recommencer."
        const val CHANGED = "Vos calendriers ont changé. Vérifiez ceux que vous partagez, puis réessayez."
    }
}

/** Phrase et champ du nom, à la place de la liste vide des calendriers. */
@Composable
internal fun FirstCalendarName(
    first: FirstCalendar,
    enabled: Boolean,
) {
    Text(FirstCalendar.PROMPT)
    val problem = first.problem
    OutlinedTextField(
        value = first.name,
        onValueChange = { first.name = it },
        modifier = Modifier.fillMaxWidth().testTag(TAG_FIRST_CALENDAR_NAME),
        enabled = enabled,
        label = { Text("Nom du calendrier") },
        placeholder = { Text("Exemple : $DEFAULT_CALENDAR_NAME") },
        supportingText =
            problem?.let {
                { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            },
        isError = problem != null,
        keyboardOptions =
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        singleLine = true,
    )
}

/** Calendriers illisibles : ce n'est pas « aucun calendrier ». */
@Composable
internal fun CalendarsUnread(onRetry: () -> Unit) {
    AgentNote(FirstCalendar.UNREAD, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    TextButton(onRetry, Modifier.testTag(TAG_AGENTS_CALENDARS_RETRY)) { Text(stringResource(R.string.account_retry)) }
}

internal const val TAG_FIRST_CALENDAR_NAME = "firstCalendarName"
internal const val TAG_FIRST_CALENDAR_WRITE = "firstCalendarWrite"
internal const val TAG_AGENTS_CALENDARS_RETRY = "agentsCalendarsRetry"
