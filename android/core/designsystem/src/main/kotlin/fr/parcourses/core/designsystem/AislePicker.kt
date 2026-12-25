package fr.parcourses.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.categorizer.CategoryClassifier
import fr.parcourses.core.categorizer.CategoryResources
import fr.parcourses.core.categorizer.ORGANIC_CATEGORY_ID
import kotlinx.coroutines.launch

/**
 * Rayon proposé au choix (#186, même nom qu'iOS) : ceux de `shared/categories/`, dans leur ordre, « Autres » à la fin.
 * Sans « Bio », qui dépend du magasin (#28).
 */
@Immutable
data class AisleOption(
    val id: String,
    val label: String,
) {
    companion object {
        val all: List<AisleOption> by lazy {
            CategoryResources
                .categories()
                .filter { it.id != ORGANIC_CATEGORY_ID }
                .map { AisleOption(it.id, it.labelFr) }
        }

        /** Nom d'un rayon ; un rayon inconnu de cette version se lit « Autres », comme il s'affiche dans la liste. */
        fun label(categoryId: String): String =
            (all.firstOrNull { it.id == categoryId } ?: all.first { it.id == CategoryClassifier.OTHER_CATEGORY_ID })
                .label
    }
}

/** Liste des rayons : toucher un rayon le choisit, sans autre validation. TalkBack lit un groupe de boutons radio. */
@Composable
internal fun AislePicker(
    label: String,
    selected: String,
    onPick: (categoryId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = TicketDimens.spaceM)
            .padding(bottom = TicketDimens.spaceL),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Text(
            stringResource(R.string.aisle_picker_note, label),
            style = MaterialTheme.typography.bodyMedium,
            color = Ticket.colors.inkMuted,
        )
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            AisleOption.all.forEach { option ->
                AisleRow(option, isSelected = option.id == selected) { onPick(option.id) }
            }
        }
    }
}

@Composable
private fun AisleRow(
    option: AisleOption,
    isSelected: Boolean,
    onPick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onPick)
            .heightIn(min = TicketDimens.touchMin)
            .testTag("$TAG_AISLE_OPTION-${option.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        if (!isLargeText()) AisleNode(option.id)
        Text(option.label, style = Ticket.type.item, color = Ticket.colors.ink, modifier = Modifier.weight(1f))
        RadioButton(
            selected = isSelected,
            onClick = null,
            colors =
                RadioButtonDefaults.colors(
                    selectedColor = Ticket.colors.accent,
                    unselectedColor = Ticket.colors.inkMuted,
                ),
        )
    }
}

/**
 * Feuille « Choisir un rayon » de l'écran Liste (#186) : toucher un rayon l'applique ([onPick]) et ferme la feuille ;
 * la fermer autrement appelle seulement [onDismiss]. En grand d'emblée quand le texte est très agrandi.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AisleSheet(
    target: AisleTarget,
    onPick: (categoryId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = isLargeText())
    val scope = rememberCoroutineScope()
    MarketModal {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = Ticket.colors.paper,
            modifier = Modifier.testTag(TAG_AISLE_SHEET),
        ) {
            Text(
                stringResource(R.string.aisle_picker_title),
                style = MaterialTheme.typography.titleLarge,
                color = Ticket.colors.ink,
                modifier =
                    Modifier
                        .padding(horizontal = TicketDimens.spaceM)
                        .padding(bottom = TicketDimens.spaceXs)
                        .semantics { heading() },
            )
            AislePicker(
                label = target.label,
                selected = target.categoryId,
                onPick = { categoryId ->
                    // La feuille se range avant que le choix ne la retire : l'animation n'est pas coupée.
                    scope.launch { sheetState.hide() }.invokeOnCompletion { onPick(categoryId) }
                },
            )
        }
    }
}

const val TAG_AISLE_SHEET = "aisle-sheet"
const val TAG_AISLE_OPTION = "aisle-option"
