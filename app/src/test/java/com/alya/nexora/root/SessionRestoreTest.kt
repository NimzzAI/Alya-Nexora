package com.alya.nexora.root

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.alya.nexora.core.common.Outcome
import com.alya.nexora.core.common.telegram.TelegramError

class SessionRestoreTest {
    @Test
    fun networkFailureKeepsCachedAccount() {
        assertFalse(requiresSessionReset(Outcome.Err("RPC timeout")))
        assertFalse(requiresSessionReset(Outcome.Ok(true)))
    }

    @Test
    fun absentOrRevokedAuthorizationClearsAccount() {
        assertTrue(requiresSessionReset(Outcome.Ok(false)))
        for (raw in listOf("RPC 406: AUTH_KEY_DUPLICATED", "RPC 401: SESSION_REVOKED")) {
            assertTrue(requiresSessionReset(Outcome.Err(raw, telegram = TelegramError.parse(raw))))
        }
    }
}
