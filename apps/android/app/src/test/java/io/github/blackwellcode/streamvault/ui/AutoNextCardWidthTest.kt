package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoNextCardWidthTest {
    @Test
    fun withoutOverlayChatTheCardIsAtMost440() {
        assertEquals(440f, autoNextCardMaxWidth(900.dp, null).value, 0.01f)
    }

    @Test
    fun besideOverlayChatTheCardLeavesRoomForTheChat() {
        // Inner display landscape ≈ 850 dp, wide chat: 46% = 391 dp → 850 − 391 − 40 = 419 dp.
        val chat = overlayChatWidth(850.dp, ChatWidth.Wide)
        assertEquals(391f, chat.value, 0.01f)
        assertEquals(419f, autoNextCardMaxWidth(850.dp, chat).value, 0.01f)
        // Wide screen: upper limit of 440 dp stays.
        assertEquals(440f, autoNextCardMaxWidth(1200.dp, overlayChatWidth(1200.dp)).value, 0.01f)
        // Very narrow: never below 200 dp.
        assertEquals(200f, autoNextCardMaxWidth(480.dp, overlayChatWidth(480.dp)).value, 0.01f)
    }

    @Test
    fun overlayChatWidthPerSetting() {
        assertEquals(200f, overlayChatWidth(600.dp, ChatWidth.Narrow).value, 0.01f)
        assertEquals(300f, overlayChatWidth(1400.dp, ChatWidth.Narrow).value, 0.01f)
        assertEquals(240f, overlayChatWidth(600.dp, ChatWidth.Medium).value, 0.01f)
        assertEquals(324f, overlayChatWidth(900.dp, ChatWidth.Medium).value, 0.01f)
        assertEquals(280f, overlayChatWidth(600.dp, ChatWidth.Wide).value, 0.01f)
        assertEquals(520f, overlayChatWidth(1400.dp, ChatWidth.Wide).value, 0.01f)
    }
}
