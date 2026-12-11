package com.alya.nexora.network.bridge

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import com.alya.nexora.core.common.Outcome
import com.alya.nexora.core.common.TelegramCredentials
import com.alya.nexora.mtproto.MtprotoNative
import com.alya.nexora.mtproto.MtprotoNativeLoader
import com.alya.nexora.network.bridge.chat.ChatOps
import com.alya.nexora.network.bridge.media.MediaOps
import com.alya.nexora.network.bridge.message.MessageOps
import com.alya.nexora.network.bridge.notify.NotifyOps
import com.alya.nexora.network.bridge.profile.ProfileOps
import com.alya.nexora.network.bridge.session.DcTxtBootstrap
import com.alya.nexora.network.bridge.session.MonotonicClock
import com.alya.nexora.network.bridge.session.SessionCore
import com.alya.nexora.network.bridge.session.SessionOps
import com.alya.nexora.network.bridge.text.TextToolsOps
import com.alya.nexora.network.bridge.updates.UpdatesOps
import com.alya.nexora.network.bridge.web.WebOps

class BridgedMtprotoClient internal constructor(
    private val apis: ClientApis,
) : MtprotoClient, SessionOps by apis.core, ChatOps by apis.chat, MessageOps by apis.message,
    ProfileOps by apis.profile, MediaOps by apis.media, WebOps by apis.web,
    NotifyOps by apis.notify, TextToolsOps by apis.textTools, UpdatesOps by apis.updates {
    constructor(
        credentials: TelegramCredentials,
        sessionPath: String,
        native: MtprotoNative = MtprotoNativeLoader.loadOrStub(),
        historyTimeoutMs: Long = 20_000,
        nativeDispatcher: CoroutineDispatcher = Dispatchers.IO,
        refreshDcSidecar: (String) -> Unit = DcTxtBootstrap::refreshSidecar,
        initConnection: ClientInitInfo? = null,
        providerAccountId: Long? = null,
    ) : this(
        ClientApis(
            SessionCore(
                credentials,
                sessionPath,
                native,
                historyTimeoutMs,
                nativeDispatcher,
                refreshDcSidecar,
                initConnection = initConnection,
                providerAccountId = providerAccountId,
            ),
        ),
    )

    internal constructor(
        credentials: TelegramCredentials,
        sessionPath: String,
        native: MtprotoNative,
        nativeDispatcher: CoroutineDispatcher,
        refreshDcSidecar: (String) -> Unit,
        clock: MonotonicClock,
        historyTimeoutMs: Long = 20_000,
        initConnection: ClientInitInfo? = null,
        providerAccountId: Long? = null,
    ) : this(
        ClientApis(
            SessionCore(
                credentials,
                sessionPath,
                native,
                historyTimeoutMs,
                nativeDispatcher,
                refreshDcSidecar,
                clock,
                initConnection,
                providerAccountId,
            ),
        ),
    )

    override fun observeConnectionStatus(context: Context): Flow<ConnectionStatus> =
        apis.core.connectionStatus.withNetworkAvailability(defaultNetworkAvailable(context.applicationContext))

    override suspend fun isLocallyAuthorized(): Outcome<Boolean> = apis.core.isLocallyAuthorized()

    override suspend fun isAuthorized(): Outcome<Boolean> = apis.core.isAuthorized()
}