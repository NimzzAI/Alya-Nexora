package com.alya.nexora.network.bridge.message

import com.alya.nexora.core.models.ScheduledMessage
import uniffi.monogram_mtproto.ScheduledMessageDto

internal fun ScheduledMessageDto.toModel(): ScheduledMessage =
    ScheduledMessage(message.toModel(), hasUnsupportedContent)
