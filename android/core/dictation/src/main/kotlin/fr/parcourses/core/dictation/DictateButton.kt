package fr.parcourses.core.dictation

import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.designsystem.TicketDimens

/** Micro du champ de saisie (#166, §7.1), à la place exacte du « + » quand le champ est vide. */
@Composable
fun DictateButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val action = stringResource(R.string.dictation_button_action)
    IconButton(
        onClick = onClick,
        modifier =
            modifier
                .sizeIn(minWidth = TicketDimens.touchMin, minHeight = TicketDimens.touchMin)
                .semantics { onClick(label = action, action = null) }
                .testTag(TAG_DICTATE),
    ) {
        Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.dictation_button))
    }
}

const val TAG_DICTATE = "dictate"
