package com.alya.nexora.network.bridge.session

import com.alya.nexora.core.common.Outcome
import com.alya.nexora.core.models.AuthState
import com.alya.nexora.core.models.DeviceSession
import com.alya.nexora.core.models.Passkey
import com.alya.nexora.core.models.PasskeyCredential
import com.alya.nexora.core.models.PasskeyLoginOptions
import com.alya.nexora.core.models.QrLogin
import com.alya.nexora.network.bridge.MtprotoTransportMode
import com.alya.nexora.network.bridge.ProxyConfig

enum class ProxyConnectionStatus { Disabled, Disconnected, Connecting, Connected, Failed }

interface SessionOps {
    suspend fun passkeysEnabled(): Outcome<Boolean> = Outcome.Ok(false)
    suspend fun initPasskeyLogin(): Outcome<PasskeyLoginOptions> = Outcome.Err("unsupported")
    suspend fun finishPasskeyLogin(
        options: PasskeyLoginOptions,
        credential: PasskeyCredential
    ): Outcome<AuthState> = Outcome.Err("unsupported")

    suspend fun initPasskeyRegistration(): Outcome<String> = Outcome.Err("unsupported")
    suspend fun registerPasskey(credential: PasskeyCredential): Outcome<Passkey> =
        Outcome.Err("unsupported")

    suspend fun getPasskeys(): Outcome<List<Passkey>> = Outcome.Err("unsupported")
    suspend fun deletePasskey(id: String): Outcome<Boolean> = Outcome.Err("unsupported")

    suspend fun exportLoginToken(): Outcome<QrLogin> = Outcome.Err("unsupported")
    suspend fun pollLoginToken(): Outcome<Boolean> = Outcome.Err("unsupported")

    suspend fun getDeviceSessions(): Outcome<List<DeviceSession>> =
        Outcome.Err("unsupported")

    suspend fun acceptLoginToken(link: String): Outcome<DeviceSession> =
        Outcome.Err("unsupported")

    suspend fun revokeDeviceSession(hash: Long): Outcome<Unit> = Outcome.Err("unsupported")

    fun proxyConnectionStatus(): ProxyConnectionStatus = ProxyConnectionStatus.Disabled
    fun setTransportMode(mode: MtprotoTransportMode): Outcome<Unit> = Outcome.Ok(Unit)
    fun configureProxy(config: ProxyConfig): Outcome<Unit> = Outcome.Ok(Unit)
    fun clearProxy(): Outcome<Unit> = Outcome.Ok(Unit)
    suspend fun pingProxy(config: ProxyConfig): Outcome<Long> =
        Outcome.Err("proxy ping unavailable")

    suspend fun isLocallyAuthorized(): Outcome<Boolean> = Outcome.Ok(false)
    suspend fun isAuthorized(): Outcome<Boolean> = Outcome.Ok(false)

    suspend fun connect(): Outcome<Unit>
    suspend fun setTestDc(enabled: Boolean): Outcome<Unit> = Outcome.Ok(Unit)
    suspend fun usesTestDc(): Outcome<Boolean> = Outcome.Ok(false)
    suspend fun sendAuthCode(phone: String): Outcome<AuthState.AwaitingCode>
    suspend fun resendAuthCode(
        phone: String,
        phoneCodeHash: String,
    ): Outcome<AuthState.AwaitingCode> = sendAuthCode(phone)

    suspend fun signIn(phone: String, phoneCodeHash: String, code: String): Outcome<AuthState>
    suspend fun checkPassword(password: String): Outcome<AuthState.Authorized>
    fun libraryVersion(): String

    /** Telegram TL layer compiled into the native library. */
    fun apiLayer(): Int = 0

    /** Applies the "Faster downloads" setting. No handle needed; takes effect next download. */
    fun applyDownloadConcurrency(lanes: Int, parts: Int) {}

    /** Effective `[lanes, parts]` after native clamping. */
    fun downloadConcurrency(): List<Int> = listOf(0, 0)

    fun setFilePartKib(kib: Int) {}
    fun setDownloadChunkKib(kib: Int) {}
    fun downloadChunkKib(): Int = 0
    fun setDownloadProgressListener(listener: ((String, Long, Long) -> Unit)?) {}

    /** Hint that a dialog is open. Media downloads yield; chats/updates keep running. */
    fun setDialogForeground(active: Boolean) {}

    /** Revokes the server authorization when possible, then tears down local state. */
    suspend fun logout(): Outcome<Unit>

    suspend fun signInWithIdToken(provider: String, idToken: String): Outcome<AuthState.Authorized> =
        Outcome.Err("unsupported")

    /** Drops the live TCP/session handle; next RPC restores from the session file. */
    fun hibernate() {}
    fun close()
}
