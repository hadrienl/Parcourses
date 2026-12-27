package fr.parcourses.feature.lists

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.model.MenusAgentCard
import fr.parcourses.core.model.shownName
import kotlinx.coroutines.launch

/** Aide à la connexion d'un agent, dans un calendrier sans aucun plat (#385). */
@Composable
internal fun MenusAgentCardView(
    card: MenusAgentCard,
    menus: MenusUi,
    actions: MenusActions,
) {
    val colors = Kitchen.colors
    Column(
        Modifier.kitchenCard().padding(TicketDimens.spaceM).testTag(TAG_MENUS_AGENT_CARD),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        // Sur `band` : le calendrier blanc de l'illustration se perdrait sur la carte.
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Kitchen.Radius.photo))
                .background(colors.band)
                .padding(TicketDimens.spaceS),
            Alignment.Center,
        ) { KitchenIllustration(KitchenIllustrations.EmptyCalendar, Modifier.width(illustration)) }
        Text(
            card.title,
            style = Kitchen.Type.dayTitle,
            color = colors.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
        Text(
            card.text,
            style = Kitchen.Type.meta,
            color = colors.inkMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        val agent = card.grantClientId
        when {
            card.state == MenusAgentCard.State.Ask -> {
                AgentRequest(Modifier.testTag(TAG_MENUS_AGENT_CARD_ACTION), card.button)
            }

            agent != null -> {
                AllowWriting(card, agent, menus, actions)
            }

            else -> {
                KitchenButton(
                    card.button,
                    actions.onAgents,
                    Modifier.fillMaxWidth().testTag(TAG_MENUS_AGENT_CARD_ACTION),
                )
            }
        }
    }
}

/** « Autoriser l’écriture » à [agent], sa confirmation et son échec. */
@Composable
private fun AllowWriting(
    card: MenusAgentCard,
    agent: String,
    menus: MenusUi,
    actions: MenusActions,
) {
    val calendar = menus.calendar ?: return
    // L'agent demandé, et non un booléen : un autre agent arrivé entre-temps n'hérite pas de la question.
    var asked by rememberSaveable(calendar.id) { mutableStateOf<String?>(null) }
    KitchenButton(
        card.button,
        { asked = agent },
        Modifier.fillMaxWidth().testTag(TAG_MENUS_AGENT_CARD_ACTION),
        enabled = !menus.busy,
    )
    if (menus.writingFailed) {
        Text(
            "Le droit n’a pas pu être donné. Vérifiez la connexion, puis réessayez.",
            style = Kitchen.Type.meta,
            color = Kitchen.colors.ink,
            textAlign = TextAlign.Center,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag(TAG_MENUS_AGENT_CARD_FAILURE)
                    .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (asked == agent) {
        val name =
            menus.snapshot.agents
                ?.find { it.clientId == agent }
                ?.shownName
                .orEmpty()
        WritingDialog(name, calendar.name, onClose = { asked = null }) {
            asked = null
            actions.onAllowWriting(agent, calendar.id)
        }
    }
}

@Composable
private fun WritingDialog(
    agent: String,
    calendar: String,
    onClose: () -> Unit,
    onAllow: () -> Unit,
) = MarketModal {
    AlertDialog(
        onDismissRequest = onClose,
        text = { Text("Autoriser $agent à ajouter, modifier et supprimer des plats dans « $calendar » ?") },
        confirmButton = {
            TextButton(onClick = onAllow, modifier = Modifier.testTag(TAG_MENUS_AGENT_ALLOW)) { Text("Autoriser") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } },
    )
}

/** Demande à dire à l'agent, et « Copier la demande » ([button]). Sur la carte des menus et après une connexion. */
@Composable
fun AgentRequest(
    button: Modifier = Modifier,
    title: String = "Copier la demande",
    background: Color = Kitchen.colors.band,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(TicketDimens.spaceS)) {
        Text(
            "« $AGENT_REQUEST »",
            style = Kitchen.Type.dishName,
            color = Kitchen.colors.ink,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Kitchen.Radius.photo))
                    .background(background)
                    .padding(TicketDimens.spaceM),
        )
        KitchenButton(
            title,
            onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Parcourses", AGENT_REQUEST)))
                    copied = true
                }
            },
            modifier = button.fillMaxWidth(),
            kind = KitchenButtonKind.Tonal,
        )
        if (copied) {
            Text(
                "Demande copiée",
                style = Kitchen.Type.meta,
                color = Kitchen.colors.ink,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag(TAG_AGENT_REQUEST_COPIED)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** Largeur de l'illustration : plus petite que sans calendrier, la semaine reste en vue. */
private val illustration = 160.dp

/** Même texte sur iOS. */
const val AGENT_REQUEST = "Prépare cinq dîners à partir de demain et ajoute-les à mon calendrier Parcourses."

const val TAG_AGENT_REQUEST_COPIED = "agentRequestCopied"
internal const val TAG_MENUS_AGENT_CARD = "menusAgentCard"
internal const val TAG_MENUS_AGENT_CARD_ACTION = "menusAgentCardAction"
internal const val TAG_MENUS_AGENT_CARD_FAILURE = "menusAgentCardFailure"
internal const val TAG_MENUS_AGENT_ALLOW = "menusAgentAllow"
