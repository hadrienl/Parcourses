package fr.parcourses.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText

/** « Voir comment ça marche » (#385) : une seule cible, compacte pour ne pas repousser l'action de la page. */
@Composable
internal fun AgentVideoRow(
    video: AgentVideo,
    status: AgentVideoStatus,
    onOpen: () -> Unit,
) {
    // En échec, un appui réessaie ; hors ligne, la ligne informe seulement.
    val opens = status != AgentVideoStatus.Offline
    InfoCard {
        val frame =
            Modifier
                .fillMaxWidth()
                .then(
                    if (opens) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier,
                ).testTag(TAG_AGENTS_VIDEO)
                .clearAndSetSemantics {
                    contentDescription = status.spoken(video)
                    if (status == AgentVideoStatus.Failed) liveRegion = LiveRegionMode.Polite
                    if (opens) {
                        role = Role.Button
                        onClick(if (status == AgentVideoStatus.Failed) "réessayer" else "lire la vidéo") {
                            onOpen()
                            true
                        }
                    }
                }.padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
        val texts: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier) {
                Text(
                    status.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = Kitchen.colors.ink,
                )
                Text(status.detail(video), style = MaterialTheme.typography.bodyMedium, color = Kitchen.colors.inkMuted)
            }
        }
        if (isLargeText()) {
            Column(frame, Arrangement.spacedBy(TicketDimens.spaceS)) {
                Poster(video, opens)
                texts(Modifier)
            }
        } else {
            Row(frame, Arrangement.spacedBy(TicketDimens.spaceM), Alignment.CenterVertically) {
                Poster(video, opens)
                texts(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Poster(
    video: AgentVideo,
    opens: Boolean,
) = Box(
    Modifier.size(84.dp, 105.dp).clip(RoundedCornerShape(Kitchen.Radius.photo)).background(Kitchen.colors.band),
    Alignment.Center,
) {
    Image(painterResource(video.poster), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    if (opens) {
        Icon(
            Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(playBadge)
                    .padding(9.dp)
                    .size(24.dp),
        )
    }
}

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

private val playBadge = Color(0xE62A1F17)

/** iOS : mêmes identifiants. */
internal const val TAG_AGENTS_VIDEO = "agentsVideo"
internal const val TAG_AGENTS_STEP = "agentsStep"
