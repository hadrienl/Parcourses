package fr.parcourses.feature.lists

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens

/**
 * Pastille d'une suggestion du catalogue commun (#173 §7) : un toucher l'ajoute, comme les autres ; un appui long
 * ouvre un menu ancré à la pastille (« Ajouter », « Signaler « yakitori » »). TalkBack : action « Signaler ».
 * Mêmes mesures que l'`AssistChip` des autres suggestions (32 dp de haut, cible de 48 dp).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReportableSuggestionChip(
    suggestion: ItemSuggestion,
    onSuggestion: (ItemSuggestion) -> Unit,
    onReport: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val addLabel = stringResource(R.string.detail_add_suggestion, suggestion.label)
    val reportAction = stringResource(R.string.mod_report)
    val reportMenu = stringResource(R.string.mod_report_product_menu, suggestion.label)
    Box(
        Modifier
            .sizeIn(minHeight = 48.dp)
            .combinedClickable(
                onClickLabel = null,
                onLongClickLabel = reportAction,
                onLongClick = { menu = true },
                onClick = { onSuggestion(suggestion) },
            ).clearAndSetSemantics {
                contentDescription = addLabel
                role = Role.Button
                onClick { onSuggestion(suggestion).let { true } }
                onLongClick(reportAction) {
                    menu = true
                    true
                }
                customActions = listOf(CustomAccessibilityAction(reportAction) { onReport().let { true } })
            }.testTag("$TAG_SUGGESTION_REPORTABLE-${suggestion.label}"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Ticket.colors.paper,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Text(
                suggestion.label,
                style = MaterialTheme.typography.labelLarge,
                color = Ticket.colors.ink,
                modifier = Modifier.heightIn(min = 32.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Ticket.colors.paper) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.mod_add)) },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                onClick = {
                    menu = false
                    onSuggestion(suggestion)
                },
                modifier = Modifier.heightIn(min = TicketDimens.touchMin),
            )
            DropdownMenuItem(
                text = { Text(reportMenu, color = Ticket.colors.destructive) },
                leadingIcon = { Icon(FlagIcon, contentDescription = null, tint = Ticket.colors.destructive) },
                onClick = {
                    menu = false
                    onReport()
                },
                modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_MENU_REPORT),
            )
        }
    }
}

internal const val TAG_SUGGESTION_REPORTABLE = "suggestion-reportable"
