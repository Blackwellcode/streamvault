package io.github.blackwellcode.streamvault.desktop.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.platform.Prefs

class LiveAlertsTest {
    private var now = 1_000_000L

    private fun ch(name: String, live: Boolean, game: String? = null, title: String? = null) = Channel(
        name = name, displayName = name.replaceFirstChar { it.uppercase() }, avatarUrl = null, bannerUrl = null,
        live = live, vodCount = 0, latestTs = 0, twitchGame = game, twitchTitle = title,
    )

    private fun names(list: List<Channel>) = list.map { it.name }

    @Test fun firstListAlertsNothing() {
        val t = LiveAlertTracker({ now })
        assertTrue(t.update(listOf(ch("a", true), ch("b", true))).isEmpty())
    }

    @Test fun channelGoingLiveIsReportedOnce() {
        val t = LiveAlertTracker({ now })
        t.update(listOf(ch("a", false), ch("b", true)))
        assertEquals(listOf("a"), names(t.update(listOf(ch("a", true), ch("b", true)))))
        assertTrue(t.update(listOf(ch("a", true), ch("b", true))).isEmpty())
    }

    @Test fun goingOfflineIsNotReported() {
        val t = LiveAlertTracker({ now })
        t.update(listOf(ch("a", true)))
        assertTrue(t.update(listOf(ch("a", false))).isEmpty())
    }

    @Test fun flickeringWithinCooldownAlertsOnlyOnce() {
        val t = LiveAlertTracker({ now }, cooldownMs = 600_000)
        t.update(listOf(ch("a", false)))
        assertEquals(listOf("a"), names(t.update(listOf(ch("a", true)))))
        t.update(listOf(ch("a", false)))
        now += 60_000
        assertTrue(t.update(listOf(ch("a", true))).isEmpty())
        t.update(listOf(ch("a", false)))
        now += 600_000
        assertEquals(listOf("a"), names(t.update(listOf(ch("a", true)))))
    }

    @Test fun nullListResetsSoNextListIsFirstAgain() {
        val t = LiveAlertTracker({ now })
        t.update(listOf(ch("a", false)))
        assertTrue(t.update(null).isEmpty())
        assertTrue(t.update(listOf(ch("a", true))).isEmpty())
    }

    @Test fun newChannelAlreadyLiveCountsAsGoingLive() {
        val t = LiveAlertTracker({ now })
        t.update(listOf(ch("a", false)))
        assertEquals(listOf("b"), names(t.update(listOf(ch("a", false), ch("b", true)))))
    }

    @Test fun duplicateNamesAlertOnce() {
        val t = LiveAlertTracker({ now })
        t.update(emptyList())
        assertEquals(listOf("a"), names(t.update(listOf(ch("a", true), ch("a", true)))))
    }

    @Test fun alertText() {
        assertEquals(
            LiveAlertText("Pixelharbor is live", "Puzzle Game – Raid\nClick to watch"),
            liveAlertText(ch("pixelharbor", true, game = "Puzzle Game", title = "Raid")),
        )
        assertEquals(LiveAlertText("Pixelharbor is live", "Click to watch"), liveAlertText(ch("pixelharbor", true, game = " ")))
    }

    @Test fun pendingAlertIsTakenOnceWithinWindow() {
        val p = PendingLiveAlert({ now }, validMs = 30_000)
        assertNull(p.take())
        p.shown(ch("a", true))
        now += 29_000
        assertEquals("a", p.take()?.name)
        assertNull(p.take())
    }

    @Test fun summaryForSeveralChannels() {
        assertEquals(
            LiveAlertText("2 channels are live", "A, B\nClick to open"),
            liveAlertSummary(listOf(ch("a", true), ch("b", true))),
        )
    }

    @Test fun clearForgetsPendingAlert() {
        val p = PendingLiveAlert({ now })
        p.shown(ch("a", true))
        p.clear()
        assertNull(p.take())
    }

    @Test fun pendingAlertExpires() {
        val p = PendingLiveAlert({ now }, validMs = 30_000)
        p.shown(ch("a", true))
        now += 31_000
        assertNull(p.take())
    }

    @Test fun prefsDefaultOnAndPersist() {
        val prefs = LiveAlertPrefs(Prefs(null))
        assertTrue(prefs.enabled)
        prefs.enabled = false
        assertEquals(false, prefs.enabled)
        prefs.enabled = true
        assertTrue(prefs.enabled)
    }

    @Test fun mutedChannelsPersistAndFilter() {
        val store = Prefs(null)
        val prefs = LiveAlertPrefs(store)
        prefs.setMuted("a", true)
        prefs.setMuted("b", true)
        prefs.setMuted("b", false)
        assertEquals(setOf("a"), prefs.state.value.muted)
        assertEquals(setOf("a"), LiveAlertPrefs(store).state.value.muted)
        assertEquals(false, prefs.state.value.wants(ch("a", true)))
        assertTrue(prefs.state.value.wants(ch("b", true)))
        prefs.enabled = false
        assertEquals(false, prefs.state.value.wants(ch("b", true)))
    }
}
