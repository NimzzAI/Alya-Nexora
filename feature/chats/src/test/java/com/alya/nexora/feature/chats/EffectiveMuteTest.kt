package com.alya.nexora.feature.chats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.alya.nexora.core.models.Chat
import com.alya.nexora.core.models.NotifyDefaults
import com.alya.nexora.core.models.NotifySettings
import com.alya.nexora.core.models.PeerId

class EffectiveMuteTest {
    private val mutedForever = NotifySettings(muteUntil = Int.MAX_VALUE)

    @Test
    fun cachedEffectiveFlagIsKeptUntilTheDefaultsAreKnown() {
        // Room stores the effective flag, so an offline start must not clear a muted chat just
        // because `account.getNotifySettings` has not answered yet.
        val cached = listOf(Chat(PeerId(7), "Ada", muted = true, muteOverride = false))

        val rows = withEffectiveMutes(cached, NotifyDefaults(), defaultsLoaded = false)

        assertTrue(rows.single().muted)
    }

    @Test
    fun inheritedMuteIsRecomputedOnceTheDefaultsArrive() {
        val defaults = NotifyDefaults(users = mutedForever)
        val chat = Chat(PeerId(7), "Ada", muted = false, muteOverride = false)

        val rows = withEffectiveMutes(listOf(chat), defaults, defaultsLoaded = true)

        assertTrue(rows.single().muted)
    }

    @Test
    fun inheritedMutedChannelUsesTheBroadcastDefault() {
        val defaults = NotifyDefaults(broadcasts = mutedForever)
        val channel = Chat(
            PeerId(-100), "News", isChannel = true, muted = false, muteOverride = false,
        )

        val rows = withEffectiveMutes(listOf(channel), defaults, defaultsLoaded = true)

        assertTrue(rows.single().muted)
        assertFalse(rows.single().muteOverride)
    }

    @Test
    fun ownSettingWinsOverThePeerTypeDefault() {
        val defaults = NotifyDefaults(users = mutedForever)
        val chat = Chat(PeerId(7), "Ada", muted = false, muteOverride = true)

        val rows = withEffectiveMutes(listOf(chat), defaults, defaultsLoaded = true)

        assertFalse(rows.single().muted)
    }

    @Test
    fun ownMuteMarksTheOverrideSoLaterDefaultChangesDoNotWin() {
        val now = 1_000

        val muted = Chat(PeerId(7), "Ada").withOwnMute(now + 60, now)
        assertTrue(muted.muted)
        assertTrue(muted.muteOverride)

        val unmuted = muted.withOwnMute(0, now)
        assertFalse(unmuted.muted)
        assertTrue(unmuted.muteOverride)
    }

    @Test
    fun aPastMuteUntilIsNotMutedAndForeverIs() {
        val now = 1_000
        val chat = Chat(PeerId(7), "Ada")

        assertFalse(chat.withOwnMute(now - 1, now).muted)
        assertTrue(chat.withOwnMute(Int.MAX_VALUE, now).muted)
    }
}
