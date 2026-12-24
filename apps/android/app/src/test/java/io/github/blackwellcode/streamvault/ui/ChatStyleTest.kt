package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import androidx.compose.ui.unit.dp

class ChatStyleTest {

    @Test
    fun `chatFontSizeOf returns correct enum for each stored name`() {
        assertEquals(ChatFontSize.Small, chatFontSizeOf("Small"))
        assertEquals(ChatFontSize.Medium, chatFontSizeOf("Medium"))
        assertEquals(ChatFontSize.Large, chatFontSizeOf("Large"))
    }

    @Test
    fun `chatFontSizeOf returns Medium for null and Unknown`() {
        assertEquals(ChatFontSize.Medium, chatFontSizeOf(null))
        assertEquals(ChatFontSize.Medium, chatFontSizeOf("Unknown"))
    }

    @Test
    fun `chatBackgroundOf returns correct enum for each stored name`() {
        assertEquals(ChatBackground.Off, chatBackgroundOf("Off"))
        assertEquals(ChatBackground.Light, chatBackgroundOf("Light"))
        assertEquals(ChatBackground.Strong, chatBackgroundOf("Strong"))
    }

    @Test
    fun `chatBackgroundOf returns Light for null and Unknown`() {
        assertEquals(ChatBackground.Light, chatBackgroundOf(null))
        assertEquals(ChatBackground.Light, chatBackgroundOf("Unknown"))
    }

    @Test
    fun `chatWidthOf returns correct enum for each stored name`() {
        assertEquals(ChatWidth.Narrow, chatWidthOf("Narrow"))
        assertEquals(ChatWidth.Medium, chatWidthOf("Medium"))
        assertEquals(ChatWidth.Wide, chatWidthOf("Wide"))
    }

    @Test
    fun `chatWidthOf returns Medium for null and Unknown`() {
        assertEquals(ChatWidth.Medium, chatWidthOf(null))
        assertEquals(ChatWidth.Medium, chatWidthOf("Unknown"))
    }

    @Test
    fun `ChatStyle defaults to medium, light, medium`() {
        val style = ChatStyle()
        assertEquals(ChatFontSize.Medium, style.font)
        assertEquals(ChatBackground.Light, style.background)
        assertEquals(ChatWidth.Medium, style.width)
    }

    @Test
    fun `ChatFontSize labels and scales are correct`() {
        assertEquals("Small", ChatFontSize.Small.label)
        assertEquals(0.85f, ChatFontSize.Small.scale)
        assertEquals("Medium", ChatFontSize.Medium.label)
        assertEquals(1.0f, ChatFontSize.Medium.scale)
        assertEquals("Large", ChatFontSize.Large.label)
        assertEquals(1.2f, ChatFontSize.Large.scale)
    }

    @Test
    fun `ChatBackground labels and alpha values are correct`() {
        assertEquals("Off", ChatBackground.Off.label)
        assertEquals(0.0f, ChatBackground.Off.alpha)
        assertEquals("Light", ChatBackground.Light.label)
        assertEquals(0.38f, ChatBackground.Light.alpha)
        assertEquals("Strong", ChatBackground.Strong.label)
        assertEquals(0.62f, ChatBackground.Strong.alpha)
    }

    @Test
    fun `ChatWidth labels, fraction, min and max values are correct`() {
        assertEquals("Narrow", ChatWidth.Narrow.label)
        assertEquals(0.28f, ChatWidth.Narrow.fraction)
        assertEquals(200.dp, ChatWidth.Narrow.min)
        assertEquals(300.dp, ChatWidth.Narrow.max)
        assertEquals("Medium", ChatWidth.Medium.label)
        assertEquals(0.36f, ChatWidth.Medium.fraction)
        assertEquals(240.dp, ChatWidth.Medium.min)
        assertEquals(380.dp, ChatWidth.Medium.max)
        assertEquals("Wide", ChatWidth.Wide.label)
        assertEquals(0.46f, ChatWidth.Wide.fraction)
        assertEquals(280.dp, ChatWidth.Wide.min)
        assertEquals(520.dp, ChatWidth.Wide.max)
    }
}