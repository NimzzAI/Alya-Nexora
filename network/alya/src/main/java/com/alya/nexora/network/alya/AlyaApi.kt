package com.alya.nexora.network.alya

import com.alya.nexora.core.common.Outcome
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AlyaApi(
    baseUrl: String,
    private val tokenStore: TokenStore,
    engine: HttpClientEngine? = null,
) {
    private val baseUrl: String = baseUrl.trimEnd('/')
    private val client: HttpClient = buildClient(engine)
    private val refreshMutex = Mutex()
    private val lost = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val sessionLost: SharedFlow<Unit> = lost

    fun close() {
        client.close()
    }

    suspend fun requestEmailCode(email: String): Outcome<Unit> =
        request(
            HttpMethod.Post,
            "/v1/auth/email/request",
            ApiJson.encodeToString(EmailRequest.serializer(), EmailRequest(email)),
            authed = false,
        ) { Unit }

    suspend fun verifyEmailCode(email: String, code: String, device: String): Outcome<SessionDto> =
        storing(
            request(
                HttpMethod.Post,
                "/v1/auth/email/verify",
                ApiJson.encodeToString(EmailVerify.serializer(), EmailVerify(email, code, device)),
                authed = false,
            ) { ApiJson.decodeFromString(SessionDto.serializer(), it) },
        )

    suspend fun signInWithGoogle(idToken: String, device: String): Outcome<SessionDto> =
        storing(
            request(
                HttpMethod.Post,
                "/v1/auth/google",
                ApiJson.encodeToString(GoogleLogin.serializer(), GoogleLogin(idToken, device)),
                authed = false,
            ) { ApiJson.decodeFromString(SessionDto.serializer(), it) },
        )

    suspend fun me(): Outcome<UserDto> =
        request(HttpMethod.Get, "/v1/me") { ApiJson.decodeFromString(UserDto.serializer(), it) }

    suspend fun updateMe(displayName: String?, username: String?): Outcome<UserDto> =
        request(
            HttpMethod.Patch,
            "/v1/me",
            ApiJson.encodeToString(ProfilePatch.serializer(), ProfilePatch(displayName, username)),
        ) { ApiJson.decodeFromString(UserDto.serializer(), it) }

    suspend fun user(id: String): Outcome<PeerDto> =
        request(HttpMethod.Get, "/v1/users/$id") { ApiJson.decodeFromString(PeerDto.serializer(), it) }

    suspend fun searchUsers(query: String): Outcome<List<PeerDto>> =
        request(HttpMethod.Get, "/v1/users/search?q=" + query.encodeQuery()) {
            ApiJson.decodeFromString(UsersDto.serializer(), it).users
        }

    suspend fun chats(): Outcome<List<ChatDto>> =
        request(HttpMethod.Get, "/v1/chats") {
            ApiJson.decodeFromString(ChatsDto.serializer(), it).chats
        }

    suspend fun createDirect(userId: String): Outcome<ChatDto> =
        request(
            HttpMethod.Post,
            "/v1/chats/direct",
            ApiJson.encodeToString(DirectBody.serializer(), DirectBody(userId)),
        ) { ApiJson.decodeFromString(ChatDto.serializer(), it) }

    suspend fun createGroup(title: String, memberIds: List<String>): Outcome<ChatDto> =
        request(
            HttpMethod.Post,
            "/v1/chats/group",
            ApiJson.encodeToString(GroupBody.serializer(), GroupBody(title, memberIds)),
        ) { ApiJson.decodeFromString(ChatDto.serializer(), it) }

    suspend fun messages(chatId: String, beforeSeq: Long, limit: Int): Outcome<MessagesDto> {
        val before = if (beforeSeq > 0) "&before_seq=$beforeSeq" else ""
        return request(HttpMethod.Get, "/v1/chats/$chatId/messages?limit=$limit$before") {
            ApiJson.decodeFromString(MessagesDto.serializer(), it)
        }
    }

    suspend fun sendMessage(chatId: String, clientId: String, text: String): Outcome<MessageDto> =
        request(
            HttpMethod.Post,
            "/v1/chats/$chatId/messages",
            ApiJson.encodeToString(SendBody.serializer(), SendBody(clientId, text)),
        ) { ApiJson.decodeFromString(MessageDto.serializer(), it) }

    suspend fun markRead(chatId: String, seq: Long): Outcome<Unit> =
        request(
            HttpMethod.Post,
            "/v1/chats/$chatId/read",
            ApiJson.encodeToString(ReadBody.serializer(), ReadBody(seq)),
        ) { Unit }

    suspend fun logout(): Outcome<Unit> {
        val current = tokenStore.load()
        if (current != null) {
            try {
                execute(
                    HttpMethod.Post,
                    "/v1/auth/logout",
                    ApiJson.encodeToString(RefreshBody.serializer(), RefreshBody(current.refreshToken)),
                    null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Unit
            }
        }
        tokenStore.clear()
        return Outcome.Ok(Unit)
    }

    suspend fun refreshSession(): Boolean = refreshAccess(null)

    fun eventStream(): Flow<ServerEvent> = channelFlow {
        val token = tokenStore.load()?.accessToken ?: throw SseHttpException(401)
        client.prepareGet(baseUrl + "/v1/events") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "text/event-stream")
            timeout {
                requestTimeoutMillis = INFINITE_MS
                socketTimeoutMillis = SSE_SOCKET_TIMEOUT_MS
            }
        }.execute { response ->
            if (!response.status.isSuccess()) throw SseHttpException(response.status.value)
            val channel = response.bodyAsChannel()
            var event = ""
            val data = StringBuilder()
            while (true) {
                val line = channel.readUTF8Line() ?: break
                if (line.isEmpty()) {
                    if (event.isNotEmpty() && data.isNotEmpty()) send(ServerEvent(event, data.toString()))
                    event = ""
                    data.setLength(0)
                } else if (line.startsWith("event:")) {
                    event = line.substring(6).trim()
                } else if (line.startsWith("data:")) {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.substring(5).trimStart())
                }
            }
        }
    }

    private fun storing(outcome: Outcome<SessionDto>): Outcome<SessionDto> {
        if (outcome is Outcome.Ok) {
            val s = outcome.value
            tokenStore.save(StoredSession(s.accessToken, s.refreshToken, s.user.id))
        }
        return outcome
    }

    private suspend fun execute(
        method: HttpMethod,
        path: String,
        bodyJson: String?,
        token: String?,
    ): HttpResponse = client.request(baseUrl + path) {
        this.method = method
        if (bodyJson != null) setBody(TextContent(bodyJson, ContentType.Application.Json))
        if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
    }

    private suspend fun <T> request(
        method: HttpMethod,
        path: String,
        bodyJson: String? = null,
        authed: Boolean = true,
        decode: (String) -> T,
    ): Outcome<T> {
        try {
            var token = if (authed) tokenStore.load()?.accessToken else null
            if (authed && token == null) return Outcome.Err(SESSION_LOST)
            var response = execute(method, path, bodyJson, token)
            if (authed && response.status == HttpStatusCode.Unauthorized) {
                if (!refreshAccess(token)) return Outcome.Err(SESSION_LOST)
                token = tokenStore.load()?.accessToken
                response = execute(method, path, bodyJson, token)
            }
            if (!response.status.isSuccess()) return errorOf(response)
            return Outcome.Ok(decode(response.bodyAsText()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Outcome.Err(e.message ?: "Network error", e)
        }
    }

    private suspend fun refreshAccess(staleToken: String?): Boolean = refreshMutex.withLock {
        val current = tokenStore.load() ?: return@withLock false
        if (staleToken != null && current.accessToken != staleToken) return@withLock true
        val response = execute(
            HttpMethod.Post,
            "/v1/auth/refresh",
            ApiJson.encodeToString(RefreshBody.serializer(), RefreshBody(current.refreshToken)),
            null,
        )
        if (!response.status.isSuccess()) {
            if (response.status == HttpStatusCode.Unauthorized) {
                tokenStore.clear()
                lost.tryEmit(Unit)
            }
            return@withLock false
        }
        val session = ApiJson.decodeFromString(SessionDto.serializer(), response.bodyAsText())
        tokenStore.save(StoredSession(session.accessToken, session.refreshToken, session.user.id))
        true
    }

    private suspend fun errorOf(response: HttpResponse): Outcome.Err {
        val text = try {
            response.bodyAsText()
        } catch (e: Exception) {
            ""
        }
        val code = try {
            ApiJson.decodeFromString(ApiErrorBody.serializer(), text).error?.code.orEmpty()
        } catch (e: Exception) {
            ""
        }
        val retryAfter = response.headers[HttpHeaders.RetryAfter]?.toIntOrNull()
        return Outcome.Err(telegramStyleError(code, response.status.value, retryAfter))
    }

    companion object {
        const val SESSION_LOST = "AUTH_KEY_UNREGISTERED"
        private const val INFINITE_MS = Long.MAX_VALUE
        private const val SSE_SOCKET_TIMEOUT_MS = 90_000L

        private fun buildClient(engine: HttpClientEngine?): HttpClient {
            val config: io.ktor.client.HttpClientConfig<*>.() -> Unit = {
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000
                    requestTimeoutMillis = 30_000
                    socketTimeoutMillis = 30_000
                }
            }
            return if (engine != null) HttpClient(engine, config) else HttpClient(OkHttp, config)
        }
    }
}

internal fun telegramStyleError(code: String, status: Int, retryAfter: Int?): String = when (code) {
    "invalid_code" -> "PHONE_CODE_INVALID"
    "invalid_email" -> "PHONE_NUMBER_INVALID"
    "cooldown", "rate_limited" -> "FLOOD_WAIT_${retryAfter ?: 60}"
    "unauthorized", "invalid_refresh_token" -> AlyaApi.SESSION_LOST
    "invalid_google_token" -> "AUTH_TOKEN_INVALID"
    "" -> "HTTP_$status"
    else -> code.uppercase()
}

private fun String.encodeQuery(): String =
    java.net.URLEncoder.encode(this, "UTF-8")
