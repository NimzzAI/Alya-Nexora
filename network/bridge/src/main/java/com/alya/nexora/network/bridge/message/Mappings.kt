package com.alya.nexora.network.bridge.message

import com.alya.nexora.core.models.Checklists
import com.alya.nexora.core.models.Message
import com.alya.nexora.core.models.MessageId
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.core.models.ReplyMarkups
import com.alya.nexora.core.models.TextEntities
import com.alya.nexora.core.models.UploadItem
import uniffi.monogram_mtproto.MessageDto
import uniffi.monogram_mtproto.MessagesPageDto

internal fun MessagesPageDto.toModel(): MessagePage = MessagePage(
    messages = messages.map { it.toModel() },
    totalCount = totalCount,
)

internal fun MessageDto.toModel(): Message = Message(
    id = MessageId(chatId = PeerId(chatId), id = id),
    senderId = senderId?.let(::PeerId),
    text = text,
    date = date,
    editDate = editDate,
    outgoing = outgoing,
    mediaPreviewRestricted = mediaPreviewRestricted != false,
    summaryFromLanguage = summaryFromLanguage,
    mediaCacheKey = mediaCacheKey,
    mediaKind = mediaKind,
    thumbCacheKey = thumbCacheKey,
    mediaDuration = mediaDuration,
    mediaWidth = mediaWidth,
    mediaHeight = mediaHeight,
    groupedId = groupedId,
    fileName = if (mediaKind == "todo") null else fileName,
    fileSize = fileSize,
    supportsStreaming = supportsStreaming,
    reactionsJson = reactionsJson,
    repliesCount = repliesCount,
    discussionPeerId = discussionPeerId,
    replyQuote = replyQuote,
    replyQuoteEntities = TextEntities.parse(replyQuoteEntitiesJson),
    entities = TextEntities.parse(entitiesJson),
    noforwards = noforwards,
    replyToMsgId = replyToMsgId,
    replyToTopId = replyToTopId,
    forumTopic = forumTopic,
    fwdFrom = fwdFrom,
    fwdFromId = fwdFromId,
    fwdDate = fwdDate,
    viaBot = viaBot,
    senderName = senderName,
    senderEmojiStatusDocumentId = senderEmojiStatusDocumentId,
    senderPhotoCacheKey = senderPhotoCacheKey,
    replyMarkup = ReplyMarkups.parse(replyMarkupJson),
    checklist = if (mediaKind == "todo") Checklists.parse(fileName) else null,
)

internal fun UploadItem.toDto() = uniffi.monogram_mtproto.UploadItemDto(
    path = path,
    kind = kind,
    mimeType = mimeType,
    fileName = fileName,
    caption = caption,
    entitiesJson = TextEntities.serialize(captionEntities),
    duration = duration,
    width = width,
    height = height,
    randomId = randomId,
)
