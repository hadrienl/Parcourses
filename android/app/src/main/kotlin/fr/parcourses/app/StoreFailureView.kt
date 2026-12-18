package fr.parcourses.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens

internal const val TAG_STORE_FAILURE = "store-failure"
internal const val TAG_STORE_RETRY = "store-failure-retry"

/** Attente de la base au lancement : le fond de l'app, sans indicateur (quelques millisecondes). */
@Composable
internal fun StorageOpeningView() {
    KitchenTheme { Box(Modifier.fillMaxSize().background(Kitchen.colors.canvas)) }
}

/**
 * Écran d'échec d'ouverture de la base (`StoreFailureView` d'iOS) : dit quoi faire et rassure sur les données. En plus
 * d'iOS, « Réessayer ».
 */
@Composable
internal fun StoreFailureView(
    state: StorageState.Failed,
    onRetry: () -> Unit,
) {
    KitchenTheme {
        val colors = Kitchen.colors
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(colors.canvas)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .testTag(TAG_STORE_FAILURE),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
                modifier =
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .widthIn(max = 480.dp)
                        .padding(TicketDimens.spaceL),
            ) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = colors.inkMuted,
                    modifier = Modifier.size(48.dp),
                )
                Text(
                    stringResource(R.string.store_failure_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Paragraph(R.string.store_failure_advice)
                Paragraph(R.string.store_failure_reassurance)
                if (state.hasRetried && !state.isRetrying) {
                    Paragraph(
                        R.string.store_failure_again,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                // Toujours actif : désactivé pendant l'essai, il ferait perdre le focus de TalkBack.
                KitchenButton(
                    title =
                        stringResource(
                            if (state.isRetrying) R.string.store_failure_retrying else R.string.store_failure_retry,
                        ),
                    onClick = onRetry,
                    modifier = Modifier.testTag(TAG_STORE_RETRY),
                )
            }
        }
    }
}

@Composable
private fun Paragraph(
    @androidx.annotation.StringRes text: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyLarge,
        color = Kitchen.colors.ink,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}
