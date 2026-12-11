package com.alya.nexora.network.bridge.message

import com.alya.nexora.core.models.MessageSendOptions
import com.alya.nexora.core.models.OutgoingMessageResult

internal fun MessageSendOptions.toNative() = uniffi.monogram_mtproto.SendOptions(
    silent = silent, noWebpage = noWebpage, scheduleDate = scheduleDate,
)

internal fun uniffi.monogram_mtproto.OutgoingMessageResult.toModel(): OutgoingMessageResult =
    when (this) {
        is uniffi.monogram_mtproto.OutgoingMessageResult.Sent -> OutgoingMessageResult.Sent(message.toModel())
        is uniffi.monogram_mtproto.OutgoingMessageResult.Scheduled -> OutgoingMessageResult.Scheduled(
            message.toModel()
        )
    }
