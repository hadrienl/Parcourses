package fr.parcourses.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.TicketDimens

/** « Pas à pas » : chaque étape est lue en une fois, « Étape 2 sur 6 : … ». */
@Composable
internal fun AgentSteps(steps: List<AgentStep>) {
    if (steps.isEmpty()) return
    InfoSection("Pas à pas") {
        steps.forEachIndexed { index, step ->
            if (index > 0) {
                HorizontalDivider(Modifier.padding(horizontal = TicketDimens.spaceM), color = Kitchen.colors.divider)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .testTag("$TAG_AGENTS_STEP.${index + 1}")
                    .clearAndSetSemantics { contentDescription = step.spoken(index + 1, steps.size) }
                    .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceS),
                Arrangement.spacedBy(TicketDimens.spaceS),
            ) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(Kitchen.colors.accentContainer)
                        .sizeIn(minWidth = 28.dp, minHeight = 28.dp),
                    Alignment.Center,
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Kitchen.colors.onAccentContainer,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Text(step.text, style = MaterialTheme.typography.bodyMedium, color = Kitchen.colors.ink)
                    step.note?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = Kitchen.colors.inkMuted)
                    }
                }
            }
        }
    }
}

/** iOS : même identifiant. */
internal const val TAG_AGENTS_STEP = "agentsStep"
