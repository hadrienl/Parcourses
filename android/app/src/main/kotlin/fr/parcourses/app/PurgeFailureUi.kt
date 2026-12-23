package fr.parcourses.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.core.net.toUri
import fr.parcourses.core.data.account.PurgeFailure
import fr.parcourses.core.designsystem.Ticket

/**
 * « Nous écrire » (#129) : la messagerie s'ouvre sur `PurgeFailure.supportMailto`, objet seul (« Parcourses : purge
 * impossible (purge-signout-store) »), sans corps ni donnée personnelle. L'objet est aussi passé à part : toutes les
 * messageries ne lisent pas celui de l'adresse. Faux si aucune messagerie ne s'ouvre : l'écran affiche alors l'adresse
 * ([PurgeSupportAddress]), comme « Écrire un e-mail » de la suppression (#122).
 */
internal fun openPurgeSupport(
    context: Context,
    failure: PurgeFailure,
): Boolean = openSupport(context, failure.supportMailto, failure.supportSubject)

/** Messagerie ouverte sur [mailto], [subject] passé aussi à part. Faux si aucune ne s'ouvre. */
internal fun openSupport(
    context: Context,
    mailto: String,
    subject: String,
): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO, mailto.toUri()).putExtra(Intent.EXTRA_SUBJECT, subject)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        Log.i(TAG, "Aucune messagerie : $subject")
        false
    } catch (_: SecurityException) {
        // Messagerie dont l'écran n'est pas ouvert aux autres apps : même repli.
        Log.i(TAG, "Messagerie inaccessible : $subject")
        false
    }
}

/** Adresse de contact en texte sélectionnable, quand aucune messagerie ne s'ouvre. */
@Composable
internal fun PurgeSupportAddress(
    tag: String,
    modifier: Modifier = Modifier,
) {
    SelectionContainer(modifier.testTag(tag)) {
        Text(
            PurgeFailure.SUPPORT_ADDRESS,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = Ticket.colors.ink,
        )
    }
}

/**
 * Bandeau « Changement de compte inachevé » de l'écran Compte (#129) : `account.switch` laissé par un rejeu en échec,
 * seuil franchi, synchronisation arrêtée. « Réessayer » relance le rejeu ; « Nous écrire » ouvre la messagerie, sinon
 * affiche l'adresse. Il disparaît dès que le rejeu aboutit (compteur remis à 0).
 */
@Composable
internal fun SwitchBlockedBanner(
    failure: PurgeFailure,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    var noMailApp by rememberSaveable { mutableStateOf(false) }
    AccountBanner(
        Icons.Outlined.Warning,
        stringResource(R.string.account_switch_blocked_title),
        TAG_SWITCH_BLOCKED,
        stringResource(R.string.account_switch_blocked_body),
    ) {
        if (noMailApp) PurgeSupportAddress(TAG_SWITCH_BLOCKED_CONTACT_ADDRESS)
        BannerButton(stringResource(R.string.account_retry), onRetry, TAG_SWITCH_BLOCKED_RETRY)
        BannerButton(
            stringResource(R.string.purge_contact),
            onClick = { if (!openPurgeSupport(context, failure)) noMailApp = true },
            tag = TAG_SWITCH_BLOCKED_CONTACT,
            primary = false,
        )
    }
}

private const val TAG = "PurgeSupport"

internal const val TAG_SWITCH_BLOCKED = "account-switch-blocked"
internal const val TAG_SWITCH_BLOCKED_RETRY = "account-switch-blocked-retry"
internal const val TAG_SWITCH_BLOCKED_CONTACT = "account-switch-blocked-contact"
internal const val TAG_SWITCH_BLOCKED_CONTACT_ADDRESS = "account-switch-blocked-contact-address"
