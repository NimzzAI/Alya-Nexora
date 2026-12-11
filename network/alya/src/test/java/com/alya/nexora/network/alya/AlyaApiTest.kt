package com.alya.nexora.network.alya

import com.alya.nexora.core.common.Outcome
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlyaApiTest {
    private val baseUrl = "http://localhost:8080"

    @Test
    fun verifyEmailStoresTokens() {
        runBlocking {
            val store = MemoryTokenStore()
            val engine = MockEngine { request ->
                assertEquals("/v1/auth/email/verify", request.url.encodedPath)
                assertTrue(request.bodyText().contains("\"code\":\"123456\""))
                jsonOk(SESSION_JSON)
            }
            val api = AlyaApi(baseUrl, store, engine)
            val result = api.verifyEmailCode("me@example.com", "123456", "test")
            assertTrue(result is Outcome.Ok)
            assertEquals("acc2", store.load()?.accessToken)
            assertEquals("ref2", store.load()?.refreshToken)
            assertEquals("1000009", store.load()?.userId)
        }
    }

    @Test
    fun errorCodesMapToTelegramStyleMessages() {
        runBlocking {
            val engine = MockEngine {
                jsonOk("""{"error":{"code":"invalid_code","message":"x"}}""", HttpStatusCode.BadRequest)
            }
            val api = AlyaApi(baseUrl, MemoryTokenStore(), engine)
            val result = api.verifyEmailCode("me@example.com", "000000", "test")
            assertEquals("PHONE_CODE_INVALID", (result as Outcome.Err).message)
        }
    }

    @Test
    fun cooldownUsesRetryAfterHeader() {
        runBlocking {
            val engine = MockEngine {
                respond429()
            }
            val api = AlyaApi(baseUrl, MemoryTokenStore(), engine)
            val result = api.requestEmailCode("me@example.com")
            assertEquals("FLOOD_WAIT_42", (result as Outcome.Err).message)
        }
    }

    @Test
    fun expiredAccessTokenIsRefreshedOnce() {
        runBlocking {
            val store = MemoryTokenStore(StoredSession("old", "ref1", "1000009"))
            var meCalls = 0
            val engine = MockEngine { request ->
                when (request.url.encodedPath) {
                    "/v1/me" -> {
                        meCalls++
                        if (request.headers[HttpHeaders.Authorization] == "Bearer acc2") {
                            jsonOk(USER_JSON)
                        } else {
                            jsonOk("""{"error":{"code":"unauthorized","message":"x"}}""", HttpStatusCode.Unauthorized)
                        }
                    }
                    "/v1/auth/refresh" -> {
                        assertTrue(request.bodyText().contains("\"refresh_token\":\"ref1\""))
                        jsonOk(SESSION_JSON)
                    }
                    else -> jsonOk("{}", HttpStatusCode.NotFound)
                }
            }
            val api = AlyaApi(baseUrl, store, engine)
            val result = api.me()
            assertTrue(result is Outcome.Ok)
            assertEquals(2, meCalls)
            assertEquals("acc2", store.load()?.accessToken)
            assertEquals("ref2", store.load()?.refreshToken)
        }
    }

    @Test
    fun revokedRefreshTokenClearsSession() {
        runBlocking {
            val store = MemoryTokenStore(StoredSession("old", "ref1", "1000009"))
            val engine = MockEngine {
                jsonOk("""{"error":{"code":"unauthorized","message":"x"}}""", HttpStatusCode.Unauthorized)
            }
            val api = AlyaApi(baseUrl, store, engine)
            val result = api.me()
            assertEquals(AlyaApi.SESSION_LOST, (result as Outcome.Err).message)
            assertNull(store.load())
        }
    }

    @Test
    fun authedCallWithoutSessionFailsFast() {
        runBlocking {
            var called = false
            val engine = MockEngine {
                called = true
                jsonOk(USER_JSON)
            }
            val api = AlyaApi(baseUrl, MemoryTokenStore(), engine)
            val result = api.me()
            assertEquals(AlyaApi.SESSION_LOST, (result as Outcome.Err).message)
            assertEquals(false, called)
        }
    }
}

private fun io.ktor.client.engine.mock.MockRequestHandleScope.respond429() =
    io.ktor.client.engine.mock.respond(
        """{"error":{"code":"cooldown","message":"x"}}""",
        HttpStatusCode.TooManyRequests,
        io.ktor.http.headersOf(
            HttpHeaders.ContentType to listOf("application/json"),
            HttpHeaders.RetryAfter to listOf("42"),
        ),
    )
