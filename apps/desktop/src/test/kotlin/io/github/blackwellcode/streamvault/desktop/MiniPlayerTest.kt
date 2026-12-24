package io.github.blackwellcode.streamvault.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerTest {
    @Test fun originIsBottomRightWithMargin() {
        // 1920x1080 with a 48 px taskbar at the bottom.
        val area = ScreenArea(0, 0, 1920, 1032)
        assertEquals(1920 - 480 - 16 to 1032 - 360 - 16, miniWindowOrigin(area, 480, 360, 16))
    }

    @Test fun originRespectsSecondScreenOffset() {
        val area = ScreenArea(-1280, 100, 1280, 1000)
        assertEquals(-1280 + 1280 - 480 - 16 to 100 + 1000 - 360 - 16, miniWindowOrigin(area, 480, 360, 16))
    }

    @Test fun originNeverLeavesTinyArea() {
        val area = ScreenArea(10, 20, 300, 200)
        assertEquals(10 to 20, miniWindowOrigin(area, 480, 360, 16))
    }
}
