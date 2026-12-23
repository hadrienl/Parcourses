package fr.parcourses.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.data.account.AccountLinkPhase
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens

/**
 * « Connexion utilisateur » (#336) : le compte e-mail (adresse, prénom, « Se déconnecter »), ou le formulaire de
 * connexion ([form]), puis « Vos données ». Le clavier ne s'ouvre qu'en touchant un champ : la suppression reste
 * visible. Le code puis le rapprochement des listes prennent toute la page. Sans serveur, « Vos données » seulement.
 */
@Composable
internal fun UserConnectionScreen(
    account: AccountUiState,
    accountActions: AccountActions,
    onBack: () -> Unit,
    form: UserConnectionForm? = null,
    sessionLost: SessionLostActions = SessionLostActions(),
    /** Clé de session illisible : le prénom ne pourrait pas partir. */
    sessionStuck: Boolean = false,
    accountDeletion: AccountDeletionUiState = AccountDeletionUiState(),
    accountDeletionActions: AccountDeletionActions = AccountDeletionActions(),
) {
    val isEmail = account.account.kind == AccountKind.Email
    val locked = form?.state?.link?.isLocked == true
    BackHandler(enabled = locked) {}
    AccountPage(stringResource(R.string.account_user_connection), onBack.takeUnless { locked }) {
        if (form != null) {
            InfoCard {
                Column(
                    Modifier.padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
                    verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
                ) { AccountLinkSteps(form, titled = false) }
            }
        } else if (isEmail) {
            SessionLostBanner(account.account, sessionLost)
            AccountDetails(account, accountActions, nameEditable = !account.account.needsSignIn && !sessionStuck)
        }
        if (form == null || form.state.link.phase == AccountLinkPhase.EnterEmail) {
            AccountDeletionSection(
                // Code en cours d'envoi : ni retour, ni suppression.
                accountDeletion.copy(running = accountDeletion.running || locked),
                accountDeletionActions,
                isEmailAccount = form == null && isEmail,
                deviceOnly = form == null && account.account.needsSignIn,
            )
        }
    }
    AccountDialogs(account, accountActions)
}

/** Adresse, prénom modifiable, « Se déconnecter », puis la note de confidentialité. */
@Composable
private fun AccountDetails(
    state: AccountUiState,
    actions: AccountActions,
    nameEditable: Boolean,
) = InfoSection(footer = stringResource(R.string.account_note)) {
    state.account.email?.let { email ->
        // Une adresse n'a pas d'espace : trop longue pour la ligne, elle se coupe au caractère près, sans césure.
        SelectionContainer {
            AccountRow(stringResource(R.string.account_email), email, Modifier.testTag(TAG_ACCOUNT_EMAIL))
        }
    }
    AccountRow(
        stringResource(R.string.account_name),
        state.account.displayName ?: stringResource(R.string.account_name_missing),
        Modifier
            .clickable(
                enabled = nameEditable,
                onClickLabel = stringResource(R.string.account_name_edit),
                onClick = actions.onEditName,
            ).testTag(TAG_ACCOUNT_NAME),
        trailingEdit = nameEditable,
    )
    // Session perdue : on se reconnecte ou on continue sans compte (bandeau du haut).
    if (!state.account.needsSignIn) {
        ActionRow(
            stringResource(R.string.account_sign_out),
            actions.onSignOutRequest,
            Modifier.testTag(TAG_ACCOUNT_SIGN_OUT),
            icon = rememberVectorPainter(Icons.AutoMirrored.Filled.ExitToApp),
            enabled = !state.signingOut,
        )
    }
}

/** Ligne de 56 dp au moins : libellé et valeur, lus en une seule annonce, avec son action (« Modifier le prénom »). */
@Composable
private fun AccountRow(
    label: String,
    value: String,
    modifier: Modifier,
    trailingEdit: Boolean = false,
) {
    Row(
        modifier =
            modifier
                .semantics(mergeDescendants = true) {}
                .fillMaxWidth()
                .heightIn(min = TicketDimens.rowMin)
                .padding(horizontal = TicketDimens.spaceM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Ticket.colors.inkMuted)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = Ticket.colors.ink)
        }
        if (trailingEdit) Icon(Icons.Default.Edit, contentDescription = null, tint = Ticket.colors.inkMuted)
    }
}

internal const val TAG_ACCOUNT_EMAIL = "account-email"
internal const val TAG_ACCOUNT_NAME = "account-name"
