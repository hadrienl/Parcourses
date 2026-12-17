package fr.parcourses.app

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
    present(
        Route.SignIn(
            when (after) {
                null -> SignInContext.SignIn
                is AfterSignIn.Share -> SignInContext.Share
                AfterSignIn.Invitation -> SignInContext.Invitation
            },
        ),
    )
}
