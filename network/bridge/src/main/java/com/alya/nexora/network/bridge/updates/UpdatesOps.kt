package com.alya.nexora.network.bridge.updates

import kotlinx.coroutines.flow.Flow
import com.alya.nexora.core.common.Outcome
import com.alya.nexora.network.bridge.DurableUpdateSink
import com.alya.nexora.network.bridge.MtprotoUpdate
import com.alya.nexora.network.bridge.UpdatesCursor

interface UpdatesOps {
    suspend fun getUpdatesState(): Outcome<UpdatesCursor>
    fun updates(): Flow<MtprotoUpdate>
    fun sessionLost(): Flow<Unit>

    /**
     * Registers the single consumer that commits durable batches. Until one is
     * installed, saved batches stay queued and are replayed on installation.
     */
    fun installDurableUpdateSink(sink: DurableUpdateSink) = Unit
}
