package io.github.blackwellcode.streamvault.player

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** One switch, followed by the VOD and the live player. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLevelingTest {
    private val active = mutableListOf<Int>()
    private val setting = VolumeLevelingSetting(VolumeLevelingStore(FakeSharedPreferences()))

    private fun leveler() = VolumeLeveler(
        setting.enabled.value,
        create = { id -> active += id; LevelingEffect { active -= id } },
        logError = { message, e -> throw AssertionError(message, e) },
    )

    private class FakePlayer(var session: Int) {
        val listeners = mutableListOf<Player.Listener>()
        val player: ExoPlayer = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            when (method.name) {
                "getAudioSessionId" -> session
                "addListener" -> { listeners += args[0] as Player.Listener; null }
                "removeListener" -> { listeners -= args[0] as Player.Listener; null }
                else -> throw UnsupportedOperationException(method.name)
            }
        } as ExoPlayer
    }

    @Test fun switchReachesEveryRunningPlayer() = runTest {
        val vod = PlayerLeveling(backgroundScope, setting.enabled, leveler())
        val live = PlayerLeveling(backgroundScope, setting.enabled, leveler())
        runCurrent()
        vod.attach(FakePlayer(7).player)
        live.attach(FakePlayer(8).player)
        assertEquals(emptyList<Int>(), active)
        setting.setEnabled(true)
        runCurrent()
        assertEquals(listOf(7, 8), active.sorted())
        setting.setEnabled(false)
        runCurrent()
        assertEquals(emptyList<Int>(), active)
    }

    @Test fun followsTheSessionUntilThePlayerIsReleased() = runTest {
        setting.setEnabled(true)
        val leveling = PlayerLeveling(backgroundScope, setting.enabled, leveler())
        val fake = FakePlayer(session = 0)
        leveling.attach(fake.player)
        assertEquals("no session yet", emptyList<Int>(), active)
        fake.listeners.toList().forEach { it.onAudioSessionIdChanged(9) }
        assertEquals(listOf(9), active)
        leveling.detach(fake.player)
        assertEquals(emptyList<Int>(), active)
        assertTrue(fake.listeners.isEmpty())
    }

    @Test fun choiceIsSaved() {
        val prefs = FakeSharedPreferences()
        VolumeLevelingSetting(VolumeLevelingStore(prefs)).setEnabled(true)
        assertTrue(VolumeLevelingSetting(VolumeLevelingStore(prefs)).enabled.value)
    }
}
