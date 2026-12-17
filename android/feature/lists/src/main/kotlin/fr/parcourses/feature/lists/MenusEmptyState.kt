package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.TicketDimens

private val steps =
    listOf("Un calendrier, partagé ou non", "L'agent propose les plats", "La liste de courses suit")

/** Au-delà, « calendrier, » se coupait en plein mot dans trois cartes côte à côte. */
private const val STEPS_IN_COLUMN_SCALE = 1.15f

/**
 * Écran Menus sans calendrier : illustration, promesse, « Créer un calendrier », « Connecter mon agent » et les trois
 * étapes. L'illustration reste aux grandes tailles de texte (`kitchen.illustration.largeText`). Même nom qu'iOS.
 */
@Composable
fun MenusEmptyState(
    onCreate: () -> Unit,
    onAgents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier.fillMaxWidth().padding(top = TicketDimens.spaceL).testTag(TAG_MENUS_EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
    ) {
        KitchenIllustration(KitchenIllustrations.EmptyCalendar, Modifier.width(Kitchen.Metrics.emptyCalendar))
        Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
            Text(
                "Votre semaine en un coup d'œil",
                style = Kitchen.Type.screenTitle,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
            )
            Text(
                "Créez un calendrier, puis laissez votre agent y proposer des recettes. Les courses se préparent " +
                    "toutes seules.",
                style = Kitchen.Type.meta,
                color = colors.inkMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
            KitchenButton("Créer un calendrier", onCreate, Modifier.fillMaxWidth().testTag(TAG_MENUS_CREATE))
            KitchenButton(
                "Connecter mon agent",
                onAgents,
                Modifier.fillMaxWidth().testTag(TAG_MENUS_CONNECT),
                kind = KitchenButtonKind.Tonal,
            )
        }
        Steps()
    }
}

/** Onglets Menus et Recettes sans compte e-mail (#212) : ce qu'ils apportent, et « Se connecter ». */
@Composable
internal fun MenusSignedOut(
    text: String,
    account: ListsAccountUi,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = TicketDimens.spaceL).testTag(TAG_MENUS_SIGNED_OUT),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
    ) {
        KitchenIllustration(KitchenIllustrations.EmptyCalendar, Modifier.width(Kitchen.Metrics.emptyCalendar))
        Text(
            "Votre semaine en un coup d'œil",
            style = Kitchen.Type.screenTitle,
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
        if (account.canSignIn) {
            KitchenButton("Se connecter", account.onSignIn, Modifier.fillMaxWidth().testTag(TAG_MENUS_SIGN_IN))
        }
    }
}

internal const val TAG_MENUS_SIGNED_OUT = "menusSignedOut"
internal const val TAG_MENUS_SIGN_IN = "menusSignIn"

@Composable
private fun Steps() {
    if (LocalDensity.current.fontScale > STEPS_IN_COLUMN_SCALE) {
        Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
            steps.forEachIndexed { index, text -> Step(index + 1, text, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(
            Modifier.height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            steps.forEachIndexed { index, text -> Step(index + 1, text, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

@Composable
private fun Step(
    number: Int,
    text: String,
    modifier: Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier
            .clip(RoundedCornerShape(Kitchen.Radius.photo))
            .background(colors.card)
            .padding(TicketDimens.spaceS)
            .clearAndSetSemantics { contentDescription = "Étape $number : $text" },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(number.toString(), style = Kitchen.Type.dayTitle, color = colors.accent)
        Text(text, style = Kitchen.Type.chip.copy(fontWeight = null), color = colors.inkMuted)
    }
}

internal const val TAG_MENUS_EMPTY = "menusEmpty"
internal const val TAG_MENUS_CREATE = "menusCreateCalendar"
internal const val TAG_MENUS_CONNECT = "menusConnectAgent"
