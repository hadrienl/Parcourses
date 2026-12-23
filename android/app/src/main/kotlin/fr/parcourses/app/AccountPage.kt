package fr.parcourses.app

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.floatingBarInsets
import fr.parcourses.core.designsystem.isLargeText

/**
 * Page de la vue Compte (#336), au thème Marché : titre, retour, cartes qui défilent sous les barres et restent
 * au-dessus du clavier. Sans [onBack], la page ne se quitte pas (code en vérification, listes en rapprochement).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountPage(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) = KitchenTheme {
    FloatingBarsScaffold(
        color = Kitchen.colors.canvas,
        scroll = scroll,
        modifier = modifier,
        bottomBar = { Spacer(Modifier.windowInsetsBottomHeight(floatingBarInsets.union(WindowInsets.ime))) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(title, Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack, modifier = Modifier.testTag(TAG_ACCOUNT_BACK)) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.account_back),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(padding)
                .padding(vertical = TicketDimens.spaceS),
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
            content = content,
        )
    }
}

/** Ligne qui ouvre une page : libellé, [value] dessous, chevron. L'icône, décorative, s'efface en très grand texte. */
@Composable
internal fun LinkRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    icon: Painter? = null,
) = CardRow(onClick, modifier, icon, Kitchen.colors.accent) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = Kitchen.colors.ink)
        if (value != null) {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = Kitchen.colors.inkMuted)
        }
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Kitchen.colors.inkMuted)
}

/** Ligne qui agit tout de suite : son libellé prend la couleur d'action, ou [color] (suppression). */
@Composable
internal fun ActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Painter? = null,
    color: Color = Kitchen.colors.accent,
    enabled: Boolean = true,
) = CardRow(onClick, modifier, icon, color, enabled) {
    Text(title, style = MaterialTheme.typography.bodyLarge, color = color, modifier = Modifier.weight(1f))
}

/** Ligne touchable de 56 dp au moins. */
@Composable
private fun CardRow(
    onClick: () -> Unit,
    modifier: Modifier,
    icon: Painter?,
    tint: Color,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = Row(
    modifier
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .alpha(if (enabled) 1f else DISABLED_ALPHA)
        .fillMaxWidth()
        .heightIn(min = TicketDimens.rowMin)
        .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
    horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null && !isLargeText()) Icon(icon, contentDescription = null, tint = tint)
    content()
}

/** Opacité Material d'un élément désactivé. */
private const val DISABLED_ALPHA = 0.38f

internal const val TAG_ACCOUNT_BACK = "account-back"
