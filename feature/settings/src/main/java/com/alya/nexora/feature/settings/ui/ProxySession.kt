package com.alya.nexora.feature.settings.ui

import com.alya.nexora.core.common.Outcome
import com.alya.nexora.network.bridge.MtprotoTransportMode
import com.alya.nexora.network.bridge.ProxyConfig

interface ProxySession {
    fun configureProxy(config: ProxyConfig): Outcome<Unit>
    fun clearProxy(): Outcome<Unit>
    fun setTransportMode(mode: MtprotoTransportMode): Outcome<Unit>
    suspend fun testProxyConnection(): Outcome<Unit>
    suspend fun pingProxy(config: ProxyConfig): Outcome<Long>
}
