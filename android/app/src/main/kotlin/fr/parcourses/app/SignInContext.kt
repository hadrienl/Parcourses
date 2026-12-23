package fr.parcourses.app

import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import kotlinx.serialization.Serializable

/** Raison d'ouvrir « Se connecter » (maquette, écran 4) : le titre et le texte en dépendent. Même nom qu'iOS. */
@Serializable
enum class SignInContext {
    /** « Se connecter ». */
    SignIn,

    /** « Partager » sur un compte anonyme. */
    Share,

    /** Lien d'invitation ouvert sur un compte anonyme, ou « Changer de compte » : le jeton attend en mémoire. */
    Invitation,
}

/**
 * Ouvre « Se connecter ». [after] : ce qui reprend ensuite. Sans suite, celle d'une connexion abandonnée (Retour) est
 * oubliée.
 */
internal fun AppNavigation.signIn(
    container: AppContainer,
    after: AfterSignIn? = null,
) {
    container.afterSignIn = after
    // Une recette ouverte cacherait la connexion demandée par un lien.
    if (after == AfterSignIn.Invitation) recipe = null
    val context =
        when (after) {
            null -> SignInContext.SignIn
            is AfterSignIn.Share -> SignInContext.Share
            AfterSignIn.Invitation -> SignInContext.Invitation
        }
    if (current is Route.UserConnection && isSigningIn) {
        // Déjà en train de se connecter depuis Compte : la page reste, avec l'adresse et l'étape du code.
        overlay[overlay.lastIndex] = Route.UserConnection(context)
    } else {
        present(Route.SignIn(context))
    }
}

/** « Connexion utilisateur », depuis Compte ou par « Changer de compte » d'une demande d'agent. */
internal fun AppNavigation.openUserConnection(container: AppContainer) {
    if (current is Route.UserConnection) return
    // Une suite abandonnée ailleurs ne reprend pas ici.
    container.afterSignIn = null
    overlay.removeAll { it is Route.UserConnection }
    if (Route.Account !in overlay) present(Route.Account)
    present(Route.UserConnection())
}

/**
 * Lien d'invitation : sa carte pour un compte e-mail connecté. Sinon, ou si « Se connecter » est déjà ouvert (le lien a
 * pu être touché dans la messagerie, en y cherchant le code), la connexion d'abord ; l'invitation s'ouvre ensuite.
 */
internal fun AppNavigation.openInvitationLink(
    container: AppContainer,
    signedIn: Boolean,
) {
    if (signedIn && !isSigningIn) openInvitationLink() else signIn(container, AfterSignIn.Invitation)
}

/**
 * Ferme « Se connecter » (✕, Retour ou fin) : l'action qu'un compte anonyme avait demandée reprend si la connexion a
 * abouti (compte e-mail) ; sinon elle est oubliée. Connexion utilisateur se ferme de même. [showsLists] : « Voir mes
 * listes » ouvre l'onglet Listes après une connexion faite depuis Compte, si rien ne reprend.
 */
internal fun AppNavigation.closeSignIn(
    container: AppContainer,
    showsLists: Boolean = false,
) {
    val fromAccount =
        when (current) {
            is Route.UserConnection -> true
            is Route.SignIn -> overlay.getOrNull(overlay.lastIndex - 1) == Route.Account
            else -> return
        }
    overlay.removeAt(overlay.lastIndex)
    val pending = container.afterSignIn.takeIf { container.accountKind.kind.value == AccountKind.Email }
    container.afterSignIn = null
    when (pending) {
        is AfterSignIn.Share -> lists.openShareList(pending.listId)
        AfterSignIn.Invitation -> if (container.pendingInvitation.value != null) openInvitationLink()
        null -> if (showsLists && fromAccount) showLists()
    }
}

/** Retour du système : même effet que ✕ sur « Se connecter » (l'action en attente reprend) et sur une invitation. */
internal fun AppNavigation.back(container: AppContainer) {
    when (current) {
        is Route.SignIn, is Route.UserConnection -> closeSignIn(container)
        is Route.Invitation -> closeInvitation(container)
        else -> back()
    }
}

/** Ferme l'invitation ouverte par son lien, jeton oublié. */
internal fun AppNavigation.closeInvitation(container: AppContainer) {
    if (current !is Route.Invitation) return
    container.forgetInvitation()
    overlay.removeAt(overlay.lastIndex)
}

/**
 * Lien d'invitation : sa carte s'ouvre directement pour un compte e-mail avec une session ; un anonyme, ou un compte
 * e-mail dont la session est perdue, se connecte d'abord.
 */
internal val AccountState.opensInvitationDirectly: Boolean
    get() = kind == AccountKind.Email && !needsSignIn
