package com.alya.nexora.root

import com.alya.nexora.core.common.Outcome
import com.alya.nexora.feature.settings.ui.ProxySession
import com.alya.nexora.network.bridge.MtprotoClient
import com.alya.nexora.network.bridge.MtprotoTransportMode
import com.alya.nexora.network.bridge.ProxyConfig

internal class ClientProxySession(private val client: MtprotoClient) : ProxySession {
    override fun configureProxy(config: ProxyConfig): Outcome<Unit> = client.configureProxy(config)
    override fun clearProxy(): Outcome<Unit> = client.clearProxy()
    override fun setTransportMode(mode: MtprotoTransportMode): Outcome<Unit> =
        client.setTransportMode(mode)

    override suspend fun testProxyConnection(): Outcome<Unit> = client.connect()
    override suspend fun pingProxy(config: ProxyConfig): Outcome<Long> = client.pingProxy(config)
}
