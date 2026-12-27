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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.model.MenuAgent
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenusAgentCard
import kotlinx.coroutines.launch

/** Aide à la connexion d'un agent, dans un calendrier sans aucun plat (#385) : [MenusAgentCard]. */
@Composable
internal fun MenusAgentCardView(
    menus: MenusUi,
    actions: MenusActions,
) {
    val calendar = menus.calendar ?: return
    val agents = menus.snapshot.agents.orEmpty()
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
                .background(Kitchen.colors.band)
                .padding(TicketDimens.spaceS),
            Alignment.Center,
        ) { KitchenIllustration(KitchenIllustrations.EmptyCalendar, Modifier.width(Kitchen.Metrics.emptyCalendar)) }
        when (MenusAgentCard.of(menus.snapshot, calendar.id)) {
            MenusAgentCard.None -> {}

            MenusAgentCard.Connect -> {
                CardTexts(
                    "Vos menus, préparés par votre agent IA",
                    "Demandez vos repas à Claude, Grok ou ChatGPT. L’agent choisit les recettes et les pose ici, " +
                        "jour par jour.",
                )
                CardButton("Connecter un agent", actions.onAgents)
            }

            MenusAgentCard.Ask -> {
                AskCard(agents.filter { it.canWrite(calendar.id) })
            }

            MenusAgentCard.ReadOnly -> {
                ReadOnlyCard(menus, calendar, agents, actions)
            }
        }
    }
}

@Composable
private fun AskCard(writers: List<MenuAgent>) {
    val only = writers.singleOrNull()
    if (only != null) {
        CardTexts("${only.shownName} peut remplir ce calendrier", "Demandez-lui vos repas, ils arriveront ici.")
    } else {
        CardTexts(
            "Vos agents peuvent remplir ce calendrier",
            "Demandez vos repas à l’un d’eux, ils arriveront ici.",
        )
    }
    AgentRequest(Modifier.testTag(TAG_MENUS_AGENT_CARD_ACTION))
}

@Composable
private fun ReadOnlyCard(
    menus: MenusUi,
    calendar: MenuCalendar,
    agents: List<MenuAgent>,
    actions: MenusActions,
) {
    val only = agents.singleOrNull()
    val title =
        if (only != null) {
            "${only.shownName} ne peut pas encore ajouter de plats"
        } else {
            "Vos agents ne peuvent pas encore ajouter de plats"
        }
    // Un jeton ne change pas de droits ; entre plusieurs agents, le choix se fait sur leur page.
    if (only == null || only.isToken) {
        CardTexts(title, "Donnez l’écriture à l’un de vos agents en le connectant de nouveau.")
        CardButton("Voir mes agents", actions.onAgents)
        return
    }
    CardTexts(
        title,
        if (only.canRead(calendar.id)) {
            "Il lit ce calendrier, sans pouvoir le modifier. Vous pouvez lui en donner le droit ici."
        } else {
            "Il n’a pas accès à ce calendrier. Vous pouvez le lui donner ici."
        },
    )
    // L'agent demandé, et non un booléen : un autre agent arrivé entre-temps n'hérite pas de la question.
    var asked by rememberSaveable(calendar.id) { mutableStateOf<String?>(null) }
    CardButton("Autoriser l’écriture", { asked = only.clientId }, enabled = !menus.busy)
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
    if (asked == only.clientId) {
        WritingDialog(only.shownName, calendar.name, onClose = { asked = null }) {
            asked = null
            actions.onAllowWriting(only.clientId, calendar.id)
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

@Composable
private fun CardTexts(
    title: String,
    text: String,
) {
    Text(
        title,
        style = Kitchen.Type.dayTitle,
        color = Kitchen.colors.ink,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { heading() },
    )
    Text(
        text,
        style = Kitchen.Type.meta,
        color = Kitchen.colors.inkMuted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CardButton(
    title: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) = KitchenButton(
    title,
    onClick,
    Modifier.fillMaxWidth().testTag(TAG_MENUS_AGENT_CARD_ACTION),
    enabled = enabled,
)

/** Demande à dire à l'agent, et « Copier la demande » ([button]). Sur la carte des menus et après une connexion. */
@Composable
fun AgentRequest(button: Modifier = Modifier) {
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
                    .background(Kitchen.colors.band)
                    .padding(TicketDimens.spaceM),
        )
        KitchenButton(
            "Copier la demande",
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

private val MenuAgent.shownName get() = name.ifBlank { "Votre agent" }

/** Même texte sur iOS. */
const val AGENT_REQUEST = "Prépare cinq dîners à partir de demain et ajoute-les à mon calendrier Parcourses."

const val TAG_AGENT_REQUEST_COPIED = "agentRequestCopied"
internal const val TAG_MENUS_AGENT_CARD = "menusAgentCard"
internal const val TAG_MENUS_AGENT_CARD_ACTION = "menusAgentCardAction"
internal const val TAG_MENUS_AGENT_CARD_FAILURE = "menusAgentCardFailure"
internal const val TAG_MENUS_AGENT_ALLOW = "menusAgentAllow"
