package fr.parcourses.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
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
    // Compteurs, et non un booléen : un retour pendant une lecture, ou un nouvel appui, la remplace.
    var returns by remember { mutableIntStateOf(0) }
    var attempts by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        if (isOpened) returns++
        onPauseOrDispose {}
    }
    LaunchedEffect(attempts, returns, pairing) {
        if (pairing) {
            isUnconnected = false
            isOpened = false
        } else if (isOpened && returns > 0) {
            if (connected) menus.loadGrants()
            val isRead = connected && menus.grantsLoaded && !menus.grantsFailed
            val isClaude = isRead && AgentConnection.includesClaude(menus.grants.map { it.text("client_name") })
            // Page quittée juste avant la réponse : l'essai est clos.
            isUnconnected = isOpened && isRead && !isClaude
            if (isClaude) isOpened = false
        }
    }
    val forget = { opened: Boolean ->
        isOpened = opened
        attempts++
        returns = 0
        isUnconnected = false
    }
    return ClaudeReturn(isUnconnected, onOpened = { forget(true) }, onLeft = { forget(false) })
}

/**
 * Bloc coloré, pour ne pas passer inaperçu comme une note sous les boutons. [announced] : lu à son apparition, et amené
 * à l'écran. Inséré au-dessus du bouton, il restait caché quand la page avait défilé (#418).
 */
@Composable
internal fun AgentNoticeCard(
    notice: AgentNotice,
    tag: String,
    announced: Boolean = false,
) {
    val colors = Kitchen.colors
    val view = remember { BringIntoViewRequester() }
    // Une seule fois par apparition : une rotation garde la place de la page. Oublié quand le bloc disparaît.
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(announced) {
        if (!announced || shown) return@LaunchedEffect
        // La place du bloc n'est mesurée qu'à l'image suivante.
        withFrameNanos {}
        // Noté avant : un doigt posé pendant le défilement l'interrompt.
        shown = true
        view.bringIntoView()
        // Plus haut que l'écran, il se lit par son début.
        view.bringIntoView(Rect(0f, 0f, 1f, 1f))
    }
    Column(
        Modifier
            .bringIntoViewRequester(view)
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
