package com.alya.nexora.network.alya

import com.alya.nexora.core.common.Outcome
import com.alya.nexora.core.models.AuthSession
import com.alya.nexora.core.models.AuthState
import com.alya.nexora.core.models.Chat
import com.alya.nexora.core.models.Folder
import com.alya.nexora.core.models.Message
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.core.models.Profile
import com.alya.nexora.network.bridge.DurableUpdateBatch
import com.alya.nexora.network.bridge.DurableUpdateSink
import com.alya.nexora.network.bridge.MtprotoClient
import com.alya.nexora.network.bridge.MtprotoUpdate
import com.alya.nexora.network.bridge.UpdatesCursor
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class AlyaClient(
    private val api: AlyaApi,
    private val tokenStore: TokenStore,
    private val deviceName: String = "Android",
) : MtprotoClient {
    private val directory = Directory()
    private val sentClientIds = ConcurrentHashMap.newKeySet<String>()
    private val generation = System.currentTimeMillis()
    private val batchIds = AtomicLong()

    @Volatile
    private var sink: DurableUpdateSink? = null

    init {
        tokenStore.load()?.let { directory.meId = it.userId }
    }

    override suspend fun connect(): Outcome<Unit> = Outcome.Ok(Unit)

    override suspend fun isLocallyAuthorized(): Outcome<Boolean> = Outcome.Ok(tokenStore.load() != null)

    override suspend fun isAuthorized(): Outcome<Boolean> {
        if (tokenStore.load() == null) return Outcome.Ok(false)
        return when (val result = api.me()) {
            is Outcome.Ok -> {
                directory.setMe(result.value)
                Outcome.Ok(true)
            }
            is Outcome.Err -> if (tokenStore.load() == null) Outcome.Ok(false) else result
        }
    }

    override suspend fun sendAuthCode(phone: String): Outcome<AuthState.AwaitingCode> {
        val email = phone.trim()
        return when (val result = api.requestEmailCode(email)) {
            is Outcome.Ok -> Outcome.Ok(
                AuthState.AwaitingCode(
                    phone = email,
                    phoneCodeHash = EMAIL_CODE_HASH,
                    codeType = "email",
                    codeLength = EMAIL_CODE_LENGTH,
                ),
            )
            is Outcome.Err -> result
        }
    }

    override suspend fun signIn(phone: String, phoneCodeHash: String, code: String): Outcome<AuthState> =
        when (val result = api.verifyEmailCode(phone.trim(), code.trim(), deviceName)) {
            is Outcome.Ok -> Outcome.Ok(authorized(result.value))
            is Outcome.Err -> result
        }

    suspend fun signInWithGoogle(idToken: String): Outcome<AuthState.Authorized> =
        when (val result = api.signInWithGoogle(idToken, deviceName)) {
            is Outcome.Ok -> Outcome.Ok(authorized(result.value))
            is Outcome.Err -> result
        }

    override suspend fun signInWithIdToken(provider: String, idToken: String): Outcome<AuthState.Authorized> =
        if (provider == "google") signInWithGoogle(idToken) else Outcome.Err("unsupported")

    override suspend fun checkPassword(password: String): Outcome<AuthState.Authorized> =
        Outcome.Err("unsupported")

    override fun libraryVersion(): String = "alya-api-1"

    override suspend fun logout(): Outcome<Unit> {
        api.logout()
        directory.clear()
        sentClientIds.clear()
        return Outcome.Ok(Unit)
    }

    override fun close() {
        api.close()
    }

    override suspend fun getChats(): Outcome<List<Chat>> = loadChats()

    override suspend fun loadMoreChats(
        offsetDate: Int,
        offsetId: Int,
        offsetPeerId: Long,
    ): Outcome<List<Chat>> = Outcome.Ok(emptyList())

    override suspend fun getFolders(): Outcome<List<Folder>> = Outcome.Ok(emptyList())

    override suspend fun readHistory(chatId: PeerId, maxId: Int): Outcome<Unit> {
        val id = when (val resolved = resolveChatId(chatId)) {
            is Outcome.Ok -> resolved.value
            is Outcome.Err -> return resolved
        }
        return api.markRead(id, maxId.toLong())
    }

    override suspend fun setTyping(chatId: PeerId, typing: Boolean): Outcome<Unit> = Outcome.Ok(Unit)

    override suspend fun getHistory(chatId: PeerId, limit: Int): Outcome<List<Message>> =
        history(chatId, limit, 0)

    override suspend fun getHistoryPage(
        chatId: PeerId,
        limit: Int,
        offsetId: Int,
        offsetDate: Int,
        addOffset: Int,
    ): Outcome<List<Message>> = history(chatId, limit, offsetId)

    override suspend fun searchMessages(
        chatId: PeerId,
        query: String,
        limit: Int,
    ): Outcome<List<Message>> = Outcome.Ok(emptyList())

    override suspend fun getPinnedMessages(chatId: PeerId, limit: Int): Outcome<List<Message>> =
        Outcome.Ok(emptyList())

    override suspend fun sendText(
        chatId: PeerId,
        text: String,
        replyToMsgId: Int,
        entitiesJson: String?,
        topMsgId: Int,
        webpageUrl: String?,
        randomId: Long,
    ): Outcome<Message> {
        val id = when (val resolved = resolveChatId(chatId)) {
            is Outcome.Ok -> resolved.value
            is Outcome.Err -> return resolved
        }
        val rid = if (randomId != 0L) randomId else Random.nextLong()
        val clientId = "c" + java.lang.Long.toHexString(rid).padStart(16, '0')
        sentClientIds.add(clientId)
        return when (val result = api.sendMessage(id, clientId, text)) {
            is Outcome.Ok -> Outcome.Ok(directory.toMessage(result.value, chatId).copy(randomId = rid))
            is Outcome.Err -> {
                sentClientIds.remove(clientId)
                result
            }
        }
    }

    override suspend fun sendPhoto(
        chatId: PeerId,
        path: String,
        caption: String,
        replyToMsgId: Int,
        topMsgId: Int,
        entitiesJson: String?,
    ): Outcome<Message> = Outcome.Err("unsupported")

    override suspend fun editText(
        chatId: PeerId,
        messageId: Int,
        text: String,
        entitiesJson: String?,
    ): Outcome<Message> = Outcome.Err("unsupported")

    override suspend fun deleteMessage(chatId: PeerId, messageId: Int, revoke: Boolean): Outcome<Unit> =
        Outcome.Err("unsupported")

    override suspend fun forwardMessage(
        fromChatId: PeerId,
        messageId: Int,
        toChatId: PeerId,
    ): Outcome<List<Message>> = Outcome.Err("unsupported")

    override suspend fun downloadMessageMedia(
        chatId: PeerId,
        messageId: Int,
        destPath: String,
    ): Outcome<String> = Outcome.Err("unsupported")

    override suspend fun downloadMessageThumb(
        chatId: PeerId,
        messageId: Int,
        destPath: String,
    ): Outcome<String> = Outcome.Err("no downloadable thumb")

    override suspend fun getProfile(peerId: PeerId): Outcome<Profile> {
        if (peerId.value > 0) {
            val userId = peerId.value.toString()
            return when (val result = api.user(userId)) {
                is Outcome.Ok -> {
                    val user = result.value
                    Outcome.Ok(
                        Profile(
                            id = peerId,
                            kind = "user",
                            title = user.displayName.ifBlank { user.username.ifBlank { "User $userId" } },
                            username = user.username.ifBlank { null },
                            isSelf = userId == directory.meId,
                        ),
                    )
                }
                is Outcome.Err -> result
            }
        }
        val title = directory.groupTitle((-peerId.value).toString()).orEmpty().ifBlank { "Group" }
        return Outcome.Ok(Profile(id = peerId, kind = "group", title = title))
    }

    override suspend fun getUpdatesState(): Outcome<UpdatesCursor> = Outcome.Ok(UpdatesCursor(0, 0, 0, 0))

    override fun sessionLost(): Flow<Unit> = api.sessionLost

    override fun installDurableUpdateSink(sink: DurableUpdateSink) {
        this.sink = sink
    }

    override fun updates(): Flow<MtprotoUpdate> = channelFlow {
        var delayMs = INITIAL_BACKOFF_MS
        while (isActive) {
            when (val chats = loadChats()) {
                is Outcome.Ok -> publish(listOf(MtprotoUpdate.ChatsChanged(chats.value))) { send(it) }
                is Outcome.Err -> Unit
            }
            try {
                api.eventStream().collect { event ->
                    delayMs = INITIAL_BACKOFF_MS
                    publish(translate(event)) { send(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SseHttpException) {
                if (e.status == 401 && !api.refreshSession()) return@channelFlow
            } catch (e: Exception) {
                Unit
            }
            delay(delayMs)
            delayMs = (delayMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    private suspend fun publish(updates: List<MtprotoUpdate>, emit: suspend (MtprotoUpdate) -> Unit) {
        if (updates.isEmpty()) return
        val target = sink
        if (target != null) {
            try {
                target.commit(
                    DurableUpdateBatch(
                        accountGeneration = generation,
                        batchId = batchIds.incrementAndGet(),
                        updates = updates,
                        cursor = null,
                        channelCursors = emptyMap(),
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Unit
            }
        }
        for (update in updates) emit(update)
    }

    private fun authorized(session: SessionDto): AuthState.Authorized {
        directory.setMe(session.user)
        return AuthState.Authorized(
            AuthSession(userId = PeerId(session.user.id.toLongOrNull() ?: 0L), dcId = FAKE_DC_ID),
        )
    }

    private suspend fun loadChats(): Outcome<List<Chat>> = when (val result = api.chats()) {
        is Outcome.Ok -> Outcome.Ok(result.value.mapNotNull { directory.toChat(it) })
        is Outcome.Err -> result
    }

    private suspend fun resolveChatId(peer: PeerId): Outcome<String> {
        directory.chatIdFor(peer)?.let { return Outcome.Ok(it) }
        if (peer.value <= 0) return Outcome.Err("PEER_ID_INVALID")
        return when (val result = api.createDirect(peer.value.toString())) {
            is Outcome.Ok -> {
                directory.remember(result.value)
                Outcome.Ok(result.value.id)
            }
            is Outcome.Err -> result
        }
    }

    private suspend fun history(chatId: PeerId, limit: Int, beforeSeq: Int): Outcome<List<Message>> {
        val id = when (val resolved = resolveChatId(chatId)) {
            is Outcome.Ok -> resolved.value
            is Outcome.Err -> return resolved
        }
        return when (val result = api.messages(id, beforeSeq.toLong(), limit.coerceIn(1, MAX_PAGE))) {
            is Outcome.Ok -> Outcome.Ok(
                result.value.messages
                    .map { directory.toMessage(it, chatId) }
                    .sortedByDescending { it.id.id },
            )
            is Outcome.Err -> result
        }
    }

    private suspend fun translate(event: ServerEvent): List<MtprotoUpdate> {
        try {
            when (event.type) {
                "message.new" -> {
                    val dto = ApiJson.decodeFromString(MessageDto.serializer(), event.data)
                    if (dto.senderId == directory.meId && sentClientIds.remove(dto.clientId)) return emptyList()
                    var peer = directory.peerFor(dto.chatId)
                    if (peer == null) {
                        loadChats()
                        peer = directory.peerFor(dto.chatId)
                    }
                    if (peer == null) return emptyList()
                    return listOf(MtprotoUpdate.NewMessage(directory.toMessage(dto, peer)))
                }
                "chat.new" -> {
                    return when (val chats = loadChats()) {
                        is Outcome.Ok -> listOf(MtprotoUpdate.ChatsChanged(chats.value))
                        is Outcome.Err -> emptyList()
                    }
                }
                "chat.read" -> {
                    val obj = ApiJson.parseToJsonElement(event.data).jsonObject
                    val chatId = obj["chat_id"]?.jsonPrimitive?.content ?: return emptyList()
                    val userId = obj["user_id"]?.jsonPrimitive?.content.orEmpty()
                    val seq = (obj["seq"]?.jsonPrimitive?.longOrNull ?: 0L).toInt()
                    val peer = directory.peerFor(chatId) ?: return emptyList()
                    return when {
                        userId == directory.meId -> listOf(MtprotoUpdate.ReadInbox(peer, seq, 0))
                        peer.value > 0 -> listOf(MtprotoUpdate.ReadOutbox(peer, seq))
                        else -> emptyList()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return emptyList()
        }
        return emptyList()
    }

    private companion object {
        const val EMAIL_CODE_HASH = "email"
        const val EMAIL_CODE_LENGTH = 6
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
        const val MAX_PAGE = 100
        const val FAKE_DC_ID = 1
    }
}
