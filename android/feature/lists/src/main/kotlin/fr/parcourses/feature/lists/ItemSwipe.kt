package fr.parcourses.feature.lists

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import fr.parcourses.core.designsystem.SwipeAction
import fr.parcourses.core.designsystem.Ticket

// Suppression d'un article sans corbeille visible : balayage, action TalkBack, touche Suppr.

/** « Supprimer », révélé par le balayage : teinte de l'accent, comme le balayage d'iOS 26. */
@Composable
internal fun deleteAction(
    label: String,
    onDelete: () -> Unit,
) = SwipeAction(label, Icons.Default.Delete, Ticket.colors.accent, Ticket.colors.onAccent, onDelete)

/**
 * Touche Suppr relâchée sur la ligne : l'équivalent clavier du balayage. Pas le retour arrière, comme sur « Mes
 * listes » : un article partirait d'une frappe destinée à la saisie.
 */
internal fun KeyEvent.isDeleteKey() = type == KeyEventType.KeyUp && key == Key.Delete
