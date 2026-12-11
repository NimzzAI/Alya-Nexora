package com.alya.nexora.core.database

import com.alya.nexora.core.database.entity.MessageEntity
import com.alya.nexora.core.database.entity.OutgoingMediaSend

data class OutgoingMediaUpload(val path: String, val mimeType: String, val message: MessageEntity)
data class OutgoingMediaAdmission(val send: OutgoingMediaSend, val draftConsumed: Boolean)
