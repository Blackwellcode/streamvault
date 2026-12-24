package io.github.blackwellcode.streamvault.ui

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.admin.AdminUser
import io.github.blackwellcode.streamvault.admin.TaskRow

/** Admin texts and validation rules: usage, users, times, task list, and file names. */
class AdminTextsTest {

    private val berlin = ZoneId.of("Europe/Berlin")

    private fun user(
        username: String = "anna",
        active: Boolean = false,
        groupName: String = "",
        isSystemAdmin: Boolean = false,
        lastSeenAt: Long = 0L,
        lastLoginAt: Long = 0L,
    ) = AdminUser(username, "$username@example.org", "user", active, null, groupName, isSystemAdmin, lastSeenAt, lastLoginAt)

    private fun task(id: Long, status: String, label: String = "t$id", type: String = "thumbnail") =
        TaskRow(id, type, status, label, attempts = 1, error = "", age = "1m")

    @Test
    fun gaugeLevelMatchesThresholds() {
        assertEquals(GaugeLevel.Ok, gaugeLevel(74))
        assertEquals(GaugeLevel.High, gaugeLevel(75))
        assertEquals(GaugeLevel.High, gaugeLevel(89))
        assertEquals(GaugeLevel.Full, gaugeLevel(90))
    }

    @Test
    fun neverSeenRequiresNoLoginAndNoActivity() {
        assertTrue(user(lastSeenAt = 0L, lastLoginAt = 0L).neverSeen)
        assertTrue(user(lastSeenAt = -1L, lastLoginAt = 0L).neverSeen)
        assertFalse(user(lastSeenAt = 1L, lastLoginAt = 0L).neverSeen)
        assertFalse(user(lastSeenAt = 0L, lastLoginAt = 1L).neverSeen)
    }

    @Test
    fun pendingUsersKeepsOnlyInactiveNonAdminNeverSeen() {
        val pending = user("waiting")
        val list = listOf(
            pending,
            user("active", active = true),
            user("admin", isSystemAdmin = true),
            user("banned", lastSeenAt = 100L),
            user("signedin", lastLoginAt = 100L),
        )
        assertEquals(listOf(pending), pendingUsers(list))
    }

    @Test
    fun userDetailsFormatsRoleGroupAndLastSeenInBerlin() {
        val seenTs = Instant.parse("2026-12-23T20:30:00Z").epochSecond
        assertEquals(
            "Main admin · Lead · last seen 23 Dec 2026, 21:30",
            userDetails(user(isSystemAdmin = true, active = false, groupName = "Lead", lastSeenAt = seenTs), berlin),
        )
        assertEquals("Active", userDetails(user(active = true), berlin))
        assertEquals("Pending approval · Friends", userDetails(user(groupName = "Friends"), berlin))
        assertEquals("Banned", userDetails(user(lastLoginAt = 10L), berlin))
    }

    @Test
    fun dateTimeTextRespectsBerlinWinterAndSummerOffset() {
        assertEquals("1 Jan 1970, 01:00", dateTimeText(0L, berlin))
        assertEquals("23 Dec 2026, 21:30", dateTimeText(Instant.parse("2026-12-23T20:30:00Z").epochSecond, berlin))
        assertEquals("1 Jul 2026, 14:15", dateTimeText(Instant.parse("2026-07-01T12:15:00Z").epochSecond, berlin))
    }

    @Test
    fun visibleTasksPrioritizesActiveAndLimitsToTwelve() {
        val tasks = (1L..13L).map { task(it, "completed") } + listOf(
            task(14L, "running"),
            task(15L, "queued"),
            task(16L, "active"),
            task(17L, "failed"),
        )
        assertEquals(
            listOf(14L, 15L, 16L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L),
            visibleTasks(tasks).map { it.id },
        )
    }

    @Test
    fun taskStatusLabelTranslatesKnownAliases() {
        listOf("completed", "DONE", "success").forEach { assertEquals("done", taskStatusLabel(it)) }
        listOf("running", "processing", "ACTIVE").forEach { assertEquals("running", taskStatusLabel(it)) }
        listOf("pending", "queued", "waiting").forEach { assertEquals("waiting", taskStatusLabel(it)) }
        listOf("failed", "error").forEach { assertEquals("Error", taskStatusLabel(it)) }
        listOf("cancelled", "canceled").forEach { assertEquals("cancelled", taskStatusLabel(it)) }
        assertEquals("Unknown", taskStatusLabel("Unknown"))
    }

    @Test
    fun taskTypeLabelTranslatesKnownTypesAndFormatsOthers() {
        assertEquals("Thumbnail", taskTypeLabel("thumbnail"))
        assertEquals("Conversion", taskTypeLabel("remux_vod"))
        assertEquals("Export chat", taskTypeLabel("export_chat"))
    }

    @Test
    fun taskFileStripsDuplicateChannelPrefix() {
        assertEquals("pixelharbor_tw_1.mp4", taskFile(task(1L, "running", "pixelharbor / pixelharbor_tw_1.mp4")))
        assertEquals("PixelHarbor_tw_1.mp4", taskFile(task(2L, "running", "pixelharbor_ / PixelHarbor_tw_1.mp4")))
        assertEquals("a_b / c.mp4", taskFile(task(3L, "running", "a / a_b / c.mp4")))
        assertEquals("pixelharbor / other.mp4", taskFile(task(4L, "running", "pixelharbor / other.mp4")))
        assertEquals("single.mp4", taskFile(task(5L, "running", "single.mp4")))
    }

    @Test
    fun isValidVodBaseNameRejectsInvalidAndControlChars() {
        assertTrue(isValidVodBaseName("stream_2026-12-23"))
        assertTrue(isValidVodBaseName("  recording  "))
        listOf("", "   ", ".", "..", "a/b", "a\\b", "a:b", "a*b", "a?b", "a\"b", "a<b", "a>b", "a|b").forEach {
            assertFalse(it, isValidVodBaseName(it))
        }
        listOf("a\u0000b", "a\nb", "a\tb", "a\u007fb").forEach {
            assertFalse(isValidVodBaseName(it))
        }
    }
}
