package fr.parcourses.feature.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens

/**
 * « En partageant, vous acceptez les règles d'utilisation. », sous « Inviter » et « Accepter » (#173 §7). Toute la
 * ligne ouvre la page des règles (cible de 48 dp).
 */
@Composable
fun RulesNote(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val note = stringResource(R.string.mod_rules_note)
    val link = stringResource(R.string.mod_rules_link)
    val start = note.indexOf(link)
    Text(
        buildAnnotatedString {
            if (start < 0) {
                append(note)
            } else {
                append(note.substring(0, start))
                withLink(LinkAnnotation.Url(RULES_URL)) { append(link) }
                append(note.substring(start + link.length))
            }
        },
        style = MaterialTheme.typography.bodySmall,
        color = Ticket.colors.inkMuted,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .clickable(onClickLabel = stringResource(R.string.mod_rules_action)) { uriHandler.openUri(RULES_URL) }
                .wrapContentHeight(Alignment.CenterVertically)
                .testTag(TAG_RULES_NOTE),
    )
}
