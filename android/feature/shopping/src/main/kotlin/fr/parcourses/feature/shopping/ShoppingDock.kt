package fr.parcourses.feature.shopping

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.DockPill
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.dockFieldColors
import fr.parcourses.core.designsystem.dockFieldTextStyle
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.type
import fr.parcourses.core.dictation.DictateButton
import fr.parcourses.core.dictation.ScreenDictation

/**
 * Bas de l'écran, à portée du pouce (#6, B3 Android) : la barre « Annuler » au-dessus, puis la barre flottante de
 * saisie (ajout en route) et le bouton d'action « Terminer ». Empilés quand le texte est très agrandi (200 %).
 */
@Composable
internal fun Dock(
    state: ShoppingUiState,
    input: TextFieldState,
    actions: ShoppingActions,
    onFinish: () -> Unit,
    dictation: ScreenDictation? = null,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // « Ouvrir le clavier », depuis le panneau de dictée.
    LaunchedEffect(dictation?.wantsKeyboard) {
        if (dictation?.wantsKeyboard == true) {
            focus.requestFocus()
            keyboard?.show()
            dictation.keyboardOpened()
        }
    }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        snapshotFlow { input.text.isNotEmpty() }.collect { actions.onEditing(focused) }
    }
    val stacked = isLargeText()
    Column(
        Modifier
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        state.undo?.let { UndoBanner(it, actions.onUndo) }
        if (state.isEverythingChecked) {
            Text(
                stringResource(R.string.shopping_all_checked),
                style = Ticket.type.title.copy(fontSize = MaterialTheme.typography.titleMedium.fontSize),
                color = Ticket.colors.ink,
            )
        }
        val field: @Composable (Modifier) -> Unit = { modifier ->
            EntryField(input, actions, onFocus = { focused = it }, dictation, modifier.focusRequester(focus))
        }
        val finish: @Composable (Modifier) -> Unit = { modifier ->
            ExtendedFloatingActionButton(
                onClick = onFinish,
                icon = { Icon(Icons.Default.Check, contentDescription = null) },
                text = { Text(stringResource(R.string.shopping_finish)) },
                containerColor = Ticket.colors.accent,
                contentColor = Ticket.colors.onAccent,
                modifier =
                    modifier
                        .heightIn(min = TicketDimens.primaryAction)
                        // Pas de `enabled` sur ce bouton : il est dit indisponible et estompé jusqu'au chargement.
                        .semantics { if (!state.isLoaded) disabled() }
                        .alpha(if (state.isLoaded) 1f else DISABLED_ALPHA)
                        .testTag(TAG_FINISH),
            )
        }
        if (stacked) {
            field(Modifier.fillMaxWidth())
            finish(Modifier.fillMaxWidth())
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
            ) {
                field(Modifier.weight(1f))
                finish(Modifier)
            }
        }
    }
}

/** Ajout en route : le champ dans la barre flottante, et son bouton « Ajouter », ou le micro sur un champ vide (#166). */
@Composable
private fun EntryField(
    input: TextFieldState,
    actions: ShoppingActions,
    onFocus: (Boolean) -> Unit,
    dictation: ScreenDictation?,
    modifier: Modifier,
) {
    val focusManager = LocalFocusManager.current
    // Comme l'écran Liste : seul le passage vide ↔ non vide recompose le bouton, pas chaque frappe (#54).
    val canSubmit by remember(input) { derivedStateOf { input.text.isNotBlank() } }
    DockPill(modifier) {
        TextField(
            state = input,
            label = { Text(stringResource(R.string.shopping_input_label), fontFamily = FontFamily.Default) },
            // Exemple de saisie avec quantité (#110), dans le champ une fois qu'il a le focus.
            placeholder = { Text(stringResource(R.string.shopping_input_example), fontFamily = FontFamily.Default) },
            textStyle = dockFieldTextStyle(),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = KeyboardActionHandler { actions.onSubmit() },
            colors = dockFieldColors(),
            modifier = Modifier.weight(1f).onFocusChanged { onFocus(it.isFocused) }.testTag(TAG_ENTRY),
        )
        if (dictation?.isAvailable == true && !canSubmit) {
            DictateButton(
                onClick = {
                    // Le clavier se ferme : il cacherait le panneau.
                    focusManager.clearFocus()
                    dictation.dictate()
                },
            )
        } else {
            IconButton(onClick = actions.onSubmit, enabled = canSubmit) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.shopping_add))
            }
        }
    }
}

/** Barre « Annuler » (Snackbar Material) : encre sur papier inversé, action à l'accent inversé. */
@Composable
internal fun UndoBanner(
    undo: ShoppingUndo,
    onUndo: () -> Unit,
) {
    val message =
        when (undo.kind) {
            ShoppingUndo.Kind.Check -> stringResource(R.string.shopping_undo_checked, undo.label)
            ShoppingUndo.Kind.NotFound -> stringResource(R.string.shopping_undo_not_found, undo.label)
        }
    Snackbar(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(TAG_UNDO_BANNER),
        action = {
            TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_UNDO)) {
                Text(stringResource(R.string.shopping_undo), color = Ticket.colors.inverseAccent)
            }
        },
    ) {
        Text(message, modifier = Modifier.padding(vertical = 4.dp))
    }
}

/** Opacité d'un contrôle indisponible (Material). */
private const val DISABLED_ALPHA = 0.38f
