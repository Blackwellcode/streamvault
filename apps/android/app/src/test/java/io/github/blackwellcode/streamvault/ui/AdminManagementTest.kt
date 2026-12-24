package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.admin.ArchiveRow
import io.github.blackwellcode.streamvault.admin.ClipSettings
import io.github.blackwellcode.streamvault.admin.SourceRow

class AdminManagementTest {
    private val old = ClipSettings(30, 0, "F9", "fast", true)

    @Test fun clipFormKeepsHotkeyAndRejectsWhatTheServerWouldChange() {
        assertEquals(ClipSettings(5, 30, "F9", "high", false), clipSettingsFrom(old, "5", "30", "high", false))
        assertEquals(120, clipSettingsFrom(old, "120", "0", "fast", true)!!.prerollSec)
        listOf("4" to "0", "121" to "0", "" to "0", "30" to "31", "30" to "").forEach { (pre, post) ->
            assertNull("$pre/$post", clipSettingsFrom(old, pre, post, "fast", true))
        }
    }

    @Test fun passwordCountsWithoutOuterSpaces() {
        assertTrue(isValidNewPassword("12345678"))
        assertFalse(isValidNewPassword(" 1234567 "))
    }

    @Test fun restartTextNamesRunningRecordings() {
        fun archive(name: String, recording: Boolean) = ArchiveRow(name, listOf(SourceRow(name, "twitch", true, false, recording, "")))
        assertTrue(restartText(listOf(archive("alpha", true), archive("beta", false))).endsWith("Recording now: alpha."))
        assertTrue(restartText(listOf(archive("beta", false))).endsWith("interrupted."))
    }
}
