package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WidthClassTest {
    @Test
    fun classifiesBoundaryWidths() {
        assertEquals(WidthClass.Compact, widthClassOf(959))
        assertEquals(WidthClass.Standard, widthClassOf(960))
        assertEquals(WidthClass.Standard, widthClassOf(1599))
        assertEquals(WidthClass.Wide, widthClassOf(1600))
        assertEquals(WidthClass.Wide, widthClassOf(2199))
        assertEquals(WidthClass.UltraWide, widthClassOf(2200))
    }

    @Test
    fun halfWidePcWindowKeepsTheSideBar() {
        assertEquals(false, phoneLayoutOf(884))
        assertEquals(false, phoneLayoutOf(700))
        assertEquals(true, phoneLayoutOf(699))
    }
}
