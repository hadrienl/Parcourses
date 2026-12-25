package fr.parcourses.core.network

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** Compte suspendu lu sur les réponses de GoTrue (#336). */
class AccountSuspensionTest {
    private val suspension = AccountSuspension()

    /** Réponse [code] à [path] ; rend le corps que lira le SDK. */
    private fun answer(
        path: String,
        code: Int,
        body: String = "{}",
    ): String {
        val request = Request.Builder().url("https://exemple.test$path").build()
        val response =
            Response
                .Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        val chain =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Interceptor.Chain::class.java)) { _, method, _ ->
                if (method.name == "request") request else response
            } as Interceptor.Chain
        return suspension.intercept(chain).body.string()
    }

    @Test
    fun aRefusedRefreshMarksTheAccountUntilASessionOpens() {
        assertEquals("le corps reste à lire", BANNED, answer("/auth/v1/token?grant_type=refresh_token", 400, BANNED))
        assertTrue(suspension.isSuspended.value)
        // Hors ligne ou panne : la suspension n'est ni levée, ni posée.
        answer("/auth/v1/token?grant_type=refresh_token", 503)
        assertTrue(suspension.isSuspended.value)
        answer("/auth/v1/verify", 200)
        assertFalse(suspension.isSuspended.value)
        answer("/auth/v1/user", 403, BANNED)
        assertTrue(suspension.isSuspended.value)
    }

    /** Code refusé pour l'adresse d'un autre compte, suspendu : le compte ouvert sur l'appareil ne l'est pas. */
    @Test
    fun aRefusedCodeSaysNothingAboutTheOpenAccount() {
        answer("/auth/v1/verify", 403, BANNED)
        answer("/auth/v1/otp", 400, BANNED)
        answer("/auth/v1/token?grant_type=password", 400, BANNED)
        assertFalse(suspension.isSuspended.value)
    }

    @Test
    fun otherRefusalsAndOtherServicesSayNothing() {
        answer("/auth/v1/token", 400, """{"error_code":"refresh_token_not_found"}""")
        answer("/rest/v1/lists", 403, BANNED)
        assertFalse(suspension.isSuspended.value)
    }

    private companion object {
        const val BANNED = """{"code":400,"error_code":"user_banned","msg":"User is banned"}"""
    }
}
