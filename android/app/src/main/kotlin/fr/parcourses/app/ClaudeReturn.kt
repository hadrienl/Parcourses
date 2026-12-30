package fr.parcourses.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.TicketDimens

/** Retour de « Ajouter à Claude » (#407). [isUnconnected] : revenu du navigateur sans que Claude soit connecté. */
internal class ClaudeReturn(
    val isUnconnected: Boolean = false,
    val onOpened: () -> Unit = {},
    val onLeft: () -> Unit = {},
)

/**
 * Au retour du navigateur, relit les agents connectés. Une demande d'approbation arrivée entre-temps ([pairing]), même
 * refusée, prouve que Claude a accepté le connecteur. Dans le doute (sans compte, lecture en échec), rien n'est dit.
 * Relu à chaque retour tant que l'essai dure : la connexion a pu se finir dans le navigateur après un premier retour.
 */
@Composable
internal fun rememberClaudeReturn(
    menus: MenusState,
    connected: Boolean,
    pairing: Boolean,
): ClaudeReturn {
    // Gardé si Android ferme l'app pendant que le navigateur est devant.
    var isOpened by rememberSaveable { mutableStateOf(false) }
    var isUnconnected by rememberSaveable { mutableStateOf(false) }
    var isBack by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        if (isOpened) isBack = true
        onPauseOrDispose {}
    }
    LaunchedEffect(isBack, pairing) {
        if (pairing) {
            isUnconnected = false
            isOpened = false
        } else if (isBack) {
            if (connected) menus.loadGrants()
            val isRead = connected && menus.grantsLoaded && !menus.grantsFailed
            val isClaude = isRead && AgentConnection.includesClaude(menus.grants.map { it.text("client_name") })
            isUnconnected = isRead && !isClaude
            if (isClaude) isOpened = false
        }
        isBack = false
    }
    val forget = { opened: Boolean ->
        isOpened = opened
        isBack = false
        isUnconnected = false
    }
    return ClaudeReturn(isUnconnected, onOpened = { forget(true) }, onLeft = { forget(false) })
}

/** Bloc coloré, pour ne pas passer inaperçu comme une note sous les boutons. [announced] : lu à son apparition. */
@Composable
internal fun AgentNoticeCard(
    notice: AgentNotice,
    tag: String,
    announced: Boolean = false,
) {
    val colors = Kitchen.colors
    Column(
        Modifier
            .padding(horizontal = TicketDimens.spaceM)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Kitchen.Radius.card))
            .background(colors.accentContainer)
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceS)
            .testTag(tag)
            .semantics(mergeDescendants = true) { if (announced) liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Text(
            notice.title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onAccentContainer,
            modifier = Modifier.semantics { heading() },
        )
        Text(notice.text, style = MaterialTheme.typography.bodyMedium, color = colors.onAccentContainer)
    }
}
