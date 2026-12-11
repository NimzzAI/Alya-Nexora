package com.alya.nexora.feature.dialog.store

import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.alya.nexora.core.common.AppLog
import com.alya.nexora.core.common.Outcome
import com.alya.nexora.core.common.PerfLog
import com.alya.nexora.core.common.telegram.TelegramError
import com.alya.nexora.core.markup.forSend
import com.alya.nexora.core.models.Chat
import com.alya.nexora.core.models.ChatActionKind
import com.alya.nexora.core.models.ForumIo
import com.alya.nexora.core.models.ForumTopic
import com.alya.nexora.core.models.InlineBotResult
import com.alya.nexora.core.models.InlineBotResults
import com.alya.nexora.core.models.Message
import com.alya.nexora.core.models.MessageId
import com.alya.nexora.core.models.MessageViewers
import com.alya.nexora.core.models.OutboxReadState
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.core.models.Profile
import com.alya.nexora.core.models.ReactionChoice
import com.alya.nexora.core.models.ReadReceiptConfig
import com.alya.nexora.core.models.ReplyButton
import com.alya.nexora.core.models.ReplyButtonType
import com.alya.nexora.core.models.ReplyMarkups
import com.alya.nexora.core.models.SavedGif
import com.alya.nexora.core.models.StickerPack
import com.alya.nexora.core.models.StyledText
import com.alya.nexora.core.models.TextEntities
import com.alya.nexora.core.models.TextEntity
import com.alya.nexora.core.models.TypingPresence
import com.alya.nexora.core.models.UploadItem
import com.alya.nexora.core.models.canForwardFrom
import com.alya.nexora.core.models.canSelectAsForwardRecipient
import com.alya.nexora.core.models.canShowMessageViewers
import com.alya.nexora.core.models.canShowOutboxReadDate
import com.alya.nexora.core.models.geoPlace
import com.alya.nexora.core.models.requiresForwardPhotoRight
import com.alya.nexora.core.models.isPlaceholderPeerTitle
import com.alya.nexora.core.models.peerAvatarCacheKey
import com.alya.nexora.core.models.playedMediaKind
import com.alya.nexora.core.models.preferredPeerTitle
import com.alya.nexora.feature.dialog.ComposerAt
import com.alya.nexora.feature.dialog.ComposerAtToken
import com.alya.nexora.feature.dialog.ComposerPanels
import com.alya.nexora.feature.dialog.DialogStore
import com.alya.nexora.feature.dialog.DraftMention
import com.alya.nexora.feature.dialog.InlineBotQuery
import com.alya.nexora.feature.dialog.MentionCandidate
import com.alya.nexora.feature.dialog.PinnedBarMemory
import com.alya.nexora.feature.dialog.SEARCH_DEBOUNCE_MS
import com.alya.nexora.feature.dialog.SavedGifMemory
import com.alya.nexora.feature.dialog.SenderTagMemory
import com.alya.nexora.feature.dialog.StickerCatalogMemory
import com.alya.nexora.feature.dialog.StickerPackMemory
import com.alya.nexora.feature.dialog.applyMessageEdit
import com.alya.nexora.feature.dialog.historyPagingAllowed
import com.alya.nexora.feature.dialog.isTransientSendFailure
import com.alya.nexora.feature.dialog.jumpNeedsFetch
import com.alya.nexora.feature.dialog.localMediaCacheKey
import com.alya.nexora.feature.dialog.localMediaPath
import com.alya.nexora.feature.dialog.mergeSenderTags
import com.alya.nexora.feature.dialog.nextRetryText
import com.alya.nexora.feature.dialog.parseUpdateMessageId
import com.alya.nexora.network.bridge.MtprotoClient
import com.alya.nexora.network.bridge.MtprotoUpdate
import kotlin.time.Duration.Companion.milliseconds

internal fun eligibleForwardTargets(
    chats: List<Chat>,
    requiresPhotos: Boolean,
    selfPeerId: PeerId?,
): List<Chat> = chats.filter {
    it.canSelectAsForwardRecipient(requiresPhotos, selfPeerId)
}

internal fun DialogExecutor.openForward(message: Message) {
    emit(Msg.ForwardHint(null))
    emit(Msg.ForwardMessage(message))
    emit(Msg.ForwardQuery(""))
    val needsPhotos = message.requiresForwardPhotoRight()
    work.launch {
        val selfId = sessionStore?.readAuthorizedUserId()
        var targets = eligibleForwardTargets(warmup?.chats().orEmpty(), needsPhotos, selfId)
        if (targets.isEmpty()) {
            when (val result = client.getChats()) {
                is Outcome.Ok -> {
                    warmup?.upsertChats(result.value)
                    targets = eligibleForwardTargets(result.value, needsPhotos, selfId)
                }
                is Outcome.Err -> handleError(result.telegramError, false)
            }
        }
        emit(Msg.ForwardTargets(targets))
    }
}

internal fun DialogExecutor.forwardTo(toChatId: PeerId) {
    val current = snapshot()
    val message = current.forwardMessage ?: return
    if (current.forwarding || !message.canForwardFrom(current.canForward)) return
    val dest = current.forwardTargets.firstOrNull { it.id == toChatId } ?: return
    emit(Msg.Forwarding(true))
    work.launch {
        when (
            val result = client.forwardMessages(
                fromChatId = chatId,
                messageIds = listOf(message.id.id),
                toChatId = dest.id,
                dropAuthor = false,
            )
        ) {
            is Outcome.Ok -> {
                if (toChatId == chatId) {
                    result.value.forEach { emit(Msg.Append(it)) }
                    warmup?.upsertMessages(result.value)
                }
                val title = snapshot().forwardTargets.firstOrNull { it.id == toChatId }?.title
                    ?: toChatId.value.toString()
                emit(Msg.ForwardHint(title))
                emit(Msg.ForwardMessage(null))
                emit(Msg.ForwardQuery(""))
            }
            is Outcome.Err -> handleError(result.telegramError, false)
        }
        emit(Msg.Forwarding(false))
    }
}
