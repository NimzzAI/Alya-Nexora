package com.alya.nexora.network.bridge.message

import org.junit.Assert.assertEquals
import org.junit.Test
import com.alya.nexora.core.models.CloudDraft
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.network.bridge.MtprotoUpdate
import com.alya.nexora.network.bridge.updates.toMtprotoUpdates
import uniffi.monogram_mtproto.UpdateEventDto

class DraftMappingTest {
    @Test
    fun draftAndDurableEventPreserveAllFields() {
        val draft = CloudDraft(
            chatId = PeerId(-1000000000007), threadId = 99, text = "fixture",
            entitiesJson = """[{"kind":"bold","offset":0,"length":7}]""",
            replyToMessageId = 123, date = 456, noWebpage = true,
            hasUnsupportedContent = true,
        )
        val native = draft.toNative()
        assertEquals(draft, native.toModel())
        assertEquals(
            listOf(MtprotoUpdate.DraftChanged(draft)),
            UpdateEventDto.DraftChanged(native).toMtprotoUpdates()
        )
    }
}
