package fr.parcourses.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.parcourses.core.data.account.AccountLink
import fr.parcourses.core.data.account.AccountLinkError
import fr.parcourses.core.data.account.AccountLinkOutcome
import fr.parcourses.core.data.account.AccountLinkPhase
import fr.parcourses.core.data.account.AccountLinkState
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.floatingBarInsets
import fr.parcourses.core.designsystem.ticketSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** État de l'écran de connexion : la liaison, et le compte à rebours de « Renvoyer le code ». */
data class AccountLinkUiState(
    val link: AccountLinkState = AccountLinkState(),
    /** Secondes avant « Renvoyer le code » ; 0 : disponible. */
    val resendIn: Int = 0,
)

data class AccountLinkActions(
    val onRequestCode: (email: String, displayName: String?) -> Unit = { _, _ -> },
    val onVerify: (String) -> Unit = {},
    val onResend: () -> Unit = {},
    val onChangeEmail: () -> Unit = {},
    val onEdit: () -> Unit = {},
    val onRetryMerge: () -> Unit = {},
)

/** Formulaire de connexion de la page, sans compte e-mail : mêmes étapes que « Se connecter » ([AccountLinkScreen]). */
internal data class UserConnectionForm(
    val state: AccountLinkUiState = AccountLinkUiState(),
    val actions: AccountLinkActions = AccountLinkActions(),
    val context: SignInContext = SignInContext.SignIn,
    val invitationLost: Boolean = false,
    /** Faux tant qu'une déconnexion attend sa purge : se connecter ouvrirait un compte qu'elle effacerait. */
    val enabled: Boolean = true,
    /** Une adresse est saisie ou effacée : une notification n'interrompt pas la saisie. */
    val onTyped: (Boolean) -> Unit = {},
    val onDone: () -> Unit = {},
    val onShowLists: () -> Unit = {},
)

/** Porte une [AccountLink] le temps de l'écran : quitter l'écran avant le code n'a rien changé. */
class AccountLinkViewModel(
    private val link: AccountLink,
    private val now: () -> Instant = { Clock.System.now() },
) : ViewModel() {
    private val tick = MutableStateFlow(now())

    val state: StateFlow<AccountLinkUiState> =
        combine(link.state, tick) { current, at -> AccountLinkUiState(current, resendIn(current, at)) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, AccountLinkUiState(link.state.value))

    val actions =
        AccountLinkActions(
            onRequestCode = { email, name -> viewModelScope.launch { link.requestCode(email, name) } },
            onVerify = { code -> viewModelScope.launch { link.verify(code) } },
            onResend = { viewModelScope.launch { link.resendCode() } },
            onChangeEmail = link::changeEmail,
            onEdit = link::clearError,
            onRetryMerge = { viewModelScope.launch { link.retryMerge() } },
        )

    init {
        viewModelScope.launch { link.prepare() }
        viewModelScope.launch {
            while (isActive) {
                delay(1.seconds)
                tick.value = now()
            }
        }
    }

    private fun resendIn(
        state: AccountLinkState,
        at: Instant,
    ): Int {
        val sent = state.codeSentAt ?: return 0
        return (AccountLink.RESEND_DELAY - (at - sent)).inWholeSeconds.toInt().coerceAtLeast(0)
    }
}

/**
 * « Se connecter » (#87, maquette `design/sharing-v1.html`, écran 4) : adresse (et prénom pour un compte anonyme),
 * puis code à 6 chiffres, puis « Bon retour » après une connexion à un compte existant. [onClose] : ✕ ou fin.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountLinkScreen(
    state: AccountLinkUiState,
    actions: AccountLinkActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    context: SignInContext = SignInContext.SignIn,
    /** Le jeton de l'invitation n'est plus en mémoire : le lien est à rouvrir après la connexion. */
    invitationLost: Boolean = false,
    /** « Voir mes listes », à la fin d'une connexion à un compte existant. */
    onShowLists: () -> Unit = onClose,
) {
    val colors = Ticket.colors
    val locked = state.link.isLocked
    BackHandler(enabled = locked) {}
    val scroll = rememberScrollState()
    FloatingBarsScaffold(
        color = colors.desk,
        scroll = scroll,
        modifier = modifier,
        bottomBar = { Spacer(Modifier.windowInsetsBottomHeight(floatingBarInsets.union(WindowInsets.ime))) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = {},
                navigationIcon = {
                    if (!locked) {
                        IconButton(onClick = onClose, modifier = Modifier.testTag(TAG_LINK_CLOSE)) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.link_close))
                        }
                    }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sheet = maxHeight - padding.calculateTopPadding() - padding.calculateBottomPadding()
            // La feuille de papier défile avec son contenu et passe, coins compris, sous la barre du haut.
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(padding)
                    .heightIn(min = sheet)
                    .ticketSheet()
                    .padding(TicketDimens.spaceM),
                verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
            ) {
                AccountLinkSteps(
                    UserConnectionForm(
                        state,
                        actions,
                        context,
                        invitationLost,
                        onDone = onClose,
                        onShowLists = onShowLists,
                    ),
                    titled = true,
                )
            }
        }
    }
}

/** Vérification du code et reprise des données : ni Retour ni fermeture (elles iraient au bout quand même). */
internal val AccountLinkState.isLocked: Boolean get() = busy || phase == AccountLinkPhase.Merging

/**
 * Étapes de la connexion, dans « Se connecter » ou dans Connexion utilisateur. [titled] : « Se connecter » en titre et
 * clavier ouvert à l'arrivée ; sinon la page porte déjà son titre, et ce qui suit le formulaire doit rester visible.
 */
@Composable
internal fun AccountLinkSteps(
    form: UserConnectionForm,
    titled: Boolean,
) {
    val link = form.state.link
    when (link.phase) {
        AccountLinkPhase.EnterEmail -> EmailStep(form, titled)
        AccountLinkPhase.EnterCode -> CodeStep(form.state, form.actions)
        AccountLinkPhase.Merging -> MergingStep(link, form.actions)
        AccountLinkPhase.Done -> DoneStep(link, form.onDone, form.onShowLists)
    }
}

@Composable
private fun Title(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        color = Ticket.colors.ink,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Ticket.colors.ink)
}

/** Pourquoi se connecter : mêmes textes qu'iOS, selon ce que la personne venait de demander. */
@Composable
private fun SignInReason(
    context: SignInContext,
    invitationLost: Boolean,
    titled: Boolean,
) {
    val share = context == SignInContext.Share
    if (titled) Title(stringResource(if (share) R.string.link_title_share else R.string.link_title))
    Body(stringResource(if (share) R.string.link_body_share else R.string.link_body))
    if (context == SignInContext.Invitation) {
        Row(
            Modifier.testTag(TAG_LINK_INVITATION),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            Icon(Icons.Default.Email, contentDescription = null, tint = Ticket.colors.ink)
            Body(
                stringResource(
                    if (invitationLost) R.string.link_body_invitation_lost else R.string.link_body_invitation,
                ),
            )
        }
    }
}

@Composable
private fun EmailStep(
    form: UserConnectionForm,
    titled: Boolean,
) {
    val state = form.state.link
    val actions = form.actions
    var email by rememberSaveable { mutableStateOf(state.email) }
    var name by rememberSaveable { mutableStateOf("") }
    val emailValid = AccountLink.normalizedEmail(email) != null
    // Prénom facultatif (même règle qu'iOS) : vide, ou valable.
    val nameValid = !state.asksDisplayName || name.isBlank() || AccountLink.cleanedDisplayName(name) != null
    val canSend = emailValid && nameValid && !state.busy && form.enabled
    val typed = email.isNotBlank()
    LaunchedEffect(typed) { form.onTyped(typed) }
    val send = {
        if (canSend) actions.onRequestCode(email, name.takeIf { state.asksDisplayName && it.isNotBlank() })
    }
    SignInReason(form.context, form.invitationLost, titled)
    OutlinedTextField(
        value = email,
        onValueChange = {
            email = it
            actions.onEdit()
        },
        enabled = form.enabled,
        label = { Text(stringResource(R.string.link_email_label)) },
        placeholder = { Text(stringResource(R.string.link_email_placeholder)) },
        singleLine = true,
        isError = state.error == AccountLinkError.InvalidEmail,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Email,
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = if (state.asksDisplayName) ImeAction.Next else ImeAction.Send,
            ),
        keyboardActions = KeyboardActions(onSend = { send() }),
        modifier =
            Modifier
                .fillMaxWidth()
                .stepFocus(if (titled) rememberInitialFocus() else remember { FocusRequester() })
                .semantics { contentType = ContentType.EmailAddress }
                .testTag(TAG_LINK_EMAIL),
    )
    if (state.asksDisplayName) DisplayNameField(name, valid = nameValid, onChange = { name = it }, onSend = send)
    UnsentWarning(state)
    // Compte e-mail qui se reconnecte (pas de prénom demandé) : une adresse bien formée refusée n'a pas de compte.
    val noAccount = !state.asksDisplayName && emailValid
    state.error?.let { ErrorMessage(requestErrorText(it, noAccount)) }
    Spacer(Modifier.heightIn(min = TicketDimens.spaceXs))
    PrimaryButton(
        text = stringResource(if (state.busy) R.string.link_sending else R.string.link_cta),
        enabled = canSend,
        busy = state.busy,
        onClick = send,
        tag = TAG_LINK_SEND,
    )
}

/** Avertissement avant de lancer : un autre compte ne reçoit pas les données de celui-ci. */
@Composable
private fun UnsentWarning(state: AccountLinkState) {
    if (state.asksDisplayName || state.unsentChanges == 0) return
    Text(
        stringResource(R.string.link_unsent_warning),
        style = MaterialTheme.typography.bodyMedium,
        color = Ticket.colors.ink,
        modifier = Modifier.testTag(TAG_LINK_UNSENT),
    )
}

@Composable
private fun CodeStep(
    state: AccountLinkUiState,
    actions: AccountLinkActions,
) {
    val link = state.link
    var code by rememberSaveable { mutableStateOf("") }
    // Code refusé : le champ se vide et garde le focus (maquette).
    val focus = rememberInitialFocus()
    LaunchedEffect(link.error) {
        if (link.error != null) {
            code = ""
            focus.requestFocus()
        }
    }
    Title(stringResource(R.string.code_title))
    Body(stringResource(R.string.code_sent_to, link.email))
    CodeField(
        value = code,
        error = link.error != null,
        enabled = !link.busy,
        onValueChange = { typed ->
            val digits = typed.filter(Char::isDigit).take(AccountLink.CODE_LENGTH)
            code = digits
            if (link.error != null) actions.onEdit()
            // Validation automatique au 6ᵉ chiffre, collage compris.
            if (digits.length == AccountLink.CODE_LENGTH) actions.onVerify(digits)
        },
        modifier = Modifier.stepFocus(focus),
    )
    link.error?.let { ErrorMessage(codeErrorText(it)) }
    if (link.busy) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        ) {
            CircularProgressIndicator(modifier = Modifier.size(size = 20.dp), color = Ticket.colors.ink)
            Text(stringResource(R.string.code_verifying), color = Ticket.colors.ink)
        }
    }
    ResendButton(state.resendIn, enabled = !link.busy) {
        code = ""
        actions.onResend()
    }
    TextButton(
        onClick = actions.onChangeEmail,
        enabled = !link.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = TicketDimens.touchMin).testTag(TAG_CODE_CHANGE),
    ) { Text(stringResource(R.string.code_change), color = Ticket.colors.ink) }
}

/** « Renvoyer le code », avec son compte à rebours ; annoncé une fois prêt. */
@Composable
private fun ResendButton(
    resendIn: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val ready = resendIn == 0
    val readyText = stringResource(R.string.code_ready)
    OutlinedButton(
        onClick = onClick,
        enabled = ready && enabled,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .semantics { if (ready) liveRegion = LiveRegionMode.Polite }
                .testTag(TAG_CODE_RESEND),
    ) {
        Text(
            if (ready) {
                stringResource(
                    R.string.code_resend,
                )
            } else {
                stringResource(R.string.code_resend_in, resendIn)
            },
            modifier = Modifier.semantics { if (ready) stateDescription = readyText },
        )
    }
}

@Composable
private fun MergingStep(
    state: AccountLinkState,
    actions: AccountLinkActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
    ) {
        // Purge d'un changement de compte inachevée : message et « Réessayer », la synchronisation reste arrêtée.
        val error = state.error
        if (error != null && !state.busy) {
            ErrorMessage(requestErrorText(error))
            PrimaryButton(
                text = stringResource(R.string.account_retry),
                enabled = true,
                busy = false,
                onClick = actions.onRetryMerge,
                tag = TAG_LINK_RETRY,
            )
            return@Column
        }
        CircularProgressIndicator(color = Ticket.colors.ink)
        Text(
            stringResource(R.string.link_merging),
            style = MaterialTheme.typography.titleMedium,
            color = Ticket.colors.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(TAG_LINK_MERGING),
        )
    }
}

@Composable
private fun DoneStep(
    state: AccountLinkState,
    onClose: () -> Unit,
    onShowLists: () -> Unit,
) {
    val colors = Ticket.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(size = 64.dp).border(2.dp, colors.accent, CircleShape),
        ) { Icon(Icons.Default.Check, contentDescription = null, tint = colors.accent) }
        val signedIn = state.outcome as? AccountLinkOutcome.SignedIn
        if (signedIn != null) {
            val title =
                signedIn.displayName?.let { stringResource(R.string.link_welcome_title, it) }
                    ?: stringResource(R.string.link_welcome_title_plain)
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() }.testTag(TAG_LINK_DONE_TITLE),
            )
            if (signedIn.addedLists > 0) {
                Text(
                    pluralStringResource(R.plurals.link_welcome_body, signedIn.addedLists, signedIn.addedLists),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Text(
                stringResource(R.string.link_linked),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() }.testTag(TAG_LINK_DONE_TITLE),
            )
        }
        PrimaryButton(
            text = stringResource(if (signedIn != null) R.string.link_welcome_cta else R.string.link_done_cta),
            enabled = true,
            busy = false,
            onClick = if (signedIn != null) onShowLists else onClose,
            tag = TAG_LINK_DONE,
        )
    }
}

internal const val TAG_LINK_INVITATION = "link-invitation"
internal const val TAG_LINK_CLOSE = "link-close"
internal const val TAG_LINK_UNSENT = "link-unsent"
internal const val TAG_LINK_RETRY = "link-retry"
internal const val TAG_LINK_EMAIL = "link-email"
internal const val TAG_LINK_NAME = "link-name"
internal const val TAG_LINK_SEND = "link-send"
internal const val TAG_LINK_ERROR = "link-error"
internal const val TAG_CODE_FIELD = "code-field"
internal const val TAG_CODE_RESEND = "code-resend"
internal const val TAG_CODE_CHANGE = "code-change"
internal const val TAG_LINK_MERGING = "link-merging"
internal const val TAG_LINK_DONE_TITLE = "link-done-title"
internal const val TAG_LINK_DONE = "link-done"
