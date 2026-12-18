package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenProgressBar
import fr.parcourses.core.designsystem.TicketDimens

/** Courses en cours : progression et prochains articles à prendre. */
@Composable
fun ShoppingCard(
    list: ListSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier
            .padding(vertical = TicketDimens.spaceS)
            .clearAndSetSemantics { contentDescription = shoppingLabel(list) },
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        ) {
            Icon(
                Icons.Filled.ShoppingCart,
                contentDescription = null,
                tint = colors.herb,
                modifier = Modifier.size(28.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(list.name, style = Kitchen.Type.dishName, color = colors.ink)
                Text(shoppingProgress(list), style = Kitchen.Type.meta, color = colors.inkMuted)
                KitchenProgressBar(if (list.total == 0) 0f else list.checked.toFloat() / list.total)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.inkMuted)
        }
        if (list.upcoming.isNotEmpty()) {
            Text(
                buildAnnotatedString {
                    append("À prendre : ")
                    withStyle(SpanStyle(color = colors.ink)) { append(upcomingText(list)) }
                },
                style = Kitchen.Type.meta,
                color = colors.inkMuted,
            )
        }
    }
}

private fun shoppingProgress(list: ListSummary): String {
    val base = "${list.checked} sur ${list.total} article${if (list.total > 1) "s" else ""}"
    return if (list.isShared) "$base · liste partagée" else base
}

private fun upcomingText(list: ListSummary): String {
    val more = list.remaining - list.upcoming.size
    val names = list.upcoming.joinToString(", ")
    return if (more > 0) "$names +$more" else names
}

private fun shoppingLabel(list: ListSummary): String =
    buildList {
        add("Courses en cours")
        add(list.name)
        add("${list.checked} sur ${list.total} articles cochés")
        if (list.isShared) add("liste partagée")
        if (list.upcoming.isNotEmpty()) {
            val more = list.remaining - list.upcoming.size
            add("à prendre : ${list.upcoming.joinToString(", ")}" + if (more > 0) " et $more autres" else "")
        }
    }.joinToString(", ")
