package com.alya.nexora.network.bridge

import com.alya.nexora.network.bridge.chat.ChatApi
import com.alya.nexora.network.bridge.media.MediaApi
import com.alya.nexora.network.bridge.message.MessageApi
import com.alya.nexora.network.bridge.notify.NotifyApi
import com.alya.nexora.network.bridge.profile.ProfileApi
import com.alya.nexora.network.bridge.session.SessionCore
import com.alya.nexora.network.bridge.text.TextToolsApi
import com.alya.nexora.network.bridge.updates.UpdatesPump
import com.alya.nexora.network.bridge.web.WebApi

internal class ClientApis(
    core: SessionCore,
) {
    internal val core: SessionCore = core
    internal val profile = ProfileApi(core)
    internal val chat = ChatApi(core)
    internal val message = MessageApi(core, profile)
    internal val media = MediaApi(core)
    internal val web = WebApi(core)
    internal val notify = NotifyApi(core)
    internal val textTools = TextToolsApi(core)
    internal val updates = UpdatesPump(core)
}