package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.model.RecipeStart

/**
 * Plats à lancer le jour affiché (#225), sur l'accueil et en tête de la vue jour : « Pour demain : Bœuf mariné, à
 * lancer ce soir » aujourd'hui, « Pour vendredi : Bœuf mariné » un jour à venir. Un appui ouvre la
 * recette. Même nom qu'iOS.
 */
@Composable
fun RecipeStartBanner(
    banner: RecipeStart.Banner,
    open: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Kitchen.Radius.card))
            .background(colors.saffronContainer)
            .padding(vertical = TicketDimens.spaceXs)
            .testTag(TAG_HOME_START_BANNER),
    ) {
        Row(
            Modifier.padding(horizontal = TicketDimens.spaceM, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            Icon(
                KitchenIcons.startAhead,
                contentDescription = null,
                tint = colors.onSaffronContainer,
                modifier = Modifier.size(16.dp),
            )
            Text(
                banner.title,
                style = Kitchen.Type.kicker,
                color = colors.onSaffronContainer,
                modifier = Modifier.semantics { heading() },
            )
        }
        banner.lines.forEach { line ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = TicketDimens.touchMin)
                    .clickable(role = Role.Button, onClickLabel = "Ouvrir la recette") { open(line.entryId) }
                    .padding(horizontal = TicketDimens.spaceM, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
            ) {
                Text(
                    line.text,
                    style = Kitchen.Type.dishName,
                    color = colors.onSaffronContainer,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.onSaffronContainer,
                )
            }
        }
    }
}
