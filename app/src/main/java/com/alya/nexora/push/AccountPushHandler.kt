package com.alya.nexora.push

import com.alya.nexora.core.common.Outcome

interface AccountPushHandler {
    fun setForeground(value: Boolean)
    suspend fun unregisterPush()
    fun stop()
    fun onFcmToken(token: String, onComplete: (() -> Unit)? = null)
    fun handleFcm(payload: String?, onComplete: (() -> Unit)? = null)
    fun decryptFcmPayload(cipher: String): Outcome<String>
    fun handleDecryptedFcmPayload(json: String, onComplete: (() -> Unit)? = null)
    fun handleNotificationAction(intent: android.content.Intent, done: () -> Unit)
}