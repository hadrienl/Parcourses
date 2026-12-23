package fr.parcourses.core.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/** Code GoTrue d'un compte suspendu : 400 au rafraîchissement, 403 à la vérification d'un code ou sur `/user`. */
const val USER_BANNED_CODE = "user_banned"

/**
 * Compte suspendu, d'après les réponses de GoTrue (#336). Lu sur le transport : le SDK rafraîchit la session tout seul,
 * efface celle d'un compte suspendu et n'en dit pas la raison ; l'app n'y verrait qu'une session disparue.
 *
 * L'état est celui du compte ouvert sur l'appareil : seuls le rafraîchissement et la lecture de sa session le posent.
 * Un code refusé (`/verify`) parle du compte de l'adresse saisie, qui peut être un autre : c'est une erreur de la
 * saisie (`AccountLinkError.Suspended`), jamais une suspension du compte ouvert.
 *
 * En mémoire seulement : après un redémarrage, l'app propose de se reconnecter, ce qui aboutit si la suspension est
 * levée, et la redit sinon. Une session ouverte ou rafraîchie la lève aussi.
 */
internal class AccountSuspension : Interceptor {
    private val current = MutableStateFlow(false)
    val isSuspended: StateFlow<Boolean> = current.asStateFlow()

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val url = chain.request().url
        when {
            response.isSuccessful -> if (OPENING_PATHS.any(url.encodedPath::endsWith)) current.value = false
            response.code in REFUSALS && url.isCurrentSession() && response.isBanned() -> current.value = true
        }
        return response
    }

    private fun HttpUrl.isCurrentSession() =
        encodedPath.endsWith("/auth/v1/user") ||
            (encodedPath.endsWith("/auth/v1/token") && queryParameter("grant_type") == "refresh_token")

    /** Copie du début de la réponse : le corps reste à lire par le SDK. */
    private fun Response.isBanned() = "\"$USER_BANNED_CODE\"" in peekBody(PEEK_BYTES).string()

    private companion object {
        val OPENING_PATHS = listOf("token", "verify", "user", "signup").map { "/auth/v1/$it" }
        val REFUSALS = setOf(400, 403)
        const val PEEK_BYTES = 4_096L
    }
}
