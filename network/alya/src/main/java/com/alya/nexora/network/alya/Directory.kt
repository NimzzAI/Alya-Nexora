package com.alya.nexora.network.alya

import com.alya.nexora.core.models.Chat
import com.alya.nexora.core.models.Message
import com.alya.nexora.core.models.MessageId
import com.alya.nexora.core.models.PeerId
import java.util.concurrent.ConcurrentHashMap

internal class Directory {
    private class Meta(val peerUserId: String?, val title: String)

    private val chats = ConcurrentHashMap<String, Meta>()
    private val dmByUser = ConcurrentHashMap<String, String>()
    private val names = ConcurrentHashMap<String, String>()

    @Volatile
    var meId: String = ""

    fun setMe(user: UserDto) {
        meId = user.id
        names[user.id] = label(user.displayName, user.username, user.email)
    }

    fun clear() {
        chats.clear()
        dmByUser.clear()
        names.clear()
        meId = ""
    }

    fun remember(dto: ChatDto) {
        val peer = dto.peer
        if (dto.kind == KIND_DIRECT && peer != null) {
            val name = label(peer.displayName, peer.username, "User ${peer.id}")
            chats[dto.id] = Meta(peer.id, name)
            dmByUser[peer.id] = dto.id
            names[peer.id] = name
        } else {
            chats[dto.id] = Meta(null, dto.title)
        }
    }

    fun peerFor(chatId: String): PeerId? {
        val meta = chats[chatId] ?: return null
        val userId = meta.peerUserId
        return if (userId != null) {
            userId.toLongOrNull()?.let { PeerId(it) }
        } else {
            chatId.toLongOrNull()?.let { PeerId(-it) }
        }
    }

    fun chatIdFor(peer: PeerId): String? = when {
        peer.value > 0 -> dmByUser[peer.value.toString()]
        peer.value < 0 -> (-peer.value).toString()
        else -> null
    }

    fun groupTitle(chatId: String): String? = chats[chatId]?.title

    fun toChat(dto: ChatDto): Chat? {
        remember(dto)
        val peerId = peerFor(dto.id) ?: return null
        val last = dto.lastMessage
        val lastSeq = last?.seq ?: 0L
        val isGroup = dto.kind != KIND_DIRECT
        return Chat(
            id = peerId,
            title = chats[dto.id]?.title.orEmpty(),
            isGroup = isGroup,
            unreadCount = dto.unread.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            lastMessagePreview = last?.text,
            lastMessageOutgoing = last != null && last.senderId == meId,
            lastMessageSenderName = if (isGroup && last != null) names[last.senderId] else null,
            lastMessageDate = last?.let { parseRfc3339Seconds(it.createdAt) },
            lastMessageId = lastSeq.toInt(),
            readInboxMaxId = (lastSeq - dto.unread).coerceAtLeast(0L).toInt(),
            accessKnown = true,
        )
    }

    fun toMessage(dto: MessageDto, peer: PeerId): Message = Message(
        id = MessageId(peer, dto.seq.toInt()),
        senderId = dto.senderId.toLongOrNull()?.let { PeerId(it) },
        text = dto.text,
        date = parseRfc3339Seconds(dto.createdAt) ?: 0L,
        outgoing = dto.senderId == meId,
        senderName = names[dto.senderId],
    )

    private fun label(display: String, username: String, fallback: String): String =
        display.ifBlank { username.ifBlank { fallback } }

    companion object {
        const val KIND_DIRECT = "direct"
    }
}
