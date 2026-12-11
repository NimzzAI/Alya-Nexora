package com.alya.nexora.network.alya

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val ApiJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
}

@Serializable
data class ApiErrorBody(val error: ApiErrorDetail? = null)

@Serializable
data class ApiErrorDetail(val code: String = "", val message: String = "")

@Serializable
data class UserDto(
    val id: String,
    val email: String = "",
    @SerialName("display_name") val displayName: String = "",
    val username: String = "",
    @SerialName("avatar_url") val avatarUrl: String = "",
)

@Serializable
data class PeerDto(
    val id: String,
    @SerialName("display_name") val displayName: String = "",
    val username: String = "",
    @SerialName("avatar_url") val avatarUrl: String = "",
)

@Serializable
data class SessionDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Int = 0,
    val user: UserDto,
)

@Serializable
data class MessageDto(
    val id: String = "",
    @SerialName("chat_id") val chatId: String,
    @SerialName("sender_id") val senderId: String,
    val seq: Long,
    @SerialName("client_id") val clientId: String = "",
    val text: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class ChatDto(
    val id: String,
    val kind: String,
    val title: String = "",
    val peer: PeerDto? = null,
    @SerialName("last_message") val lastMessage: MessageDto? = null,
    val unread: Long = 0,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class ChatsDto(val chats: List<ChatDto> = emptyList())

@Serializable
data class MessagesDto(
    val messages: List<MessageDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class UsersDto(val users: List<PeerDto> = emptyList())

@Serializable
internal data class EmailRequest(val email: String)

@Serializable
internal data class EmailVerify(val email: String, val code: String, val device: String)

@Serializable
internal data class GoogleLogin(
    @SerialName("id_token") val idToken: String,
    val device: String,
)

@Serializable
internal data class RefreshBody(
    @SerialName("refresh_token") val refreshToken: String,
    val device: String = "",
)

@Serializable
internal data class ProfilePatch(
    @SerialName("display_name") val displayName: String? = null,
    val username: String? = null,
)

@Serializable
internal data class DirectBody(@SerialName("user_id") val userId: String)

@Serializable
internal data class GroupBody(
    val title: String,
    @SerialName("member_ids") val memberIds: List<String>,
)

@Serializable
internal data class SendBody(
    @SerialName("client_id") val clientId: String,
    val text: String,
)

@Serializable
internal data class ReadBody(val seq: Long)

data class ServerEvent(val type: String, val data: String)

class SseHttpException(val status: Int) : Exception("SSE failed with HTTP $status")
