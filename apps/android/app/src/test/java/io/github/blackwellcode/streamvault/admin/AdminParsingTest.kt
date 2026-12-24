package io.github.blackwellcode.streamvault.admin

import org.junit.Assert.*
import org.junit.Test

class AdminParsingTest {
    @Test fun overviewParsesAllAreas() {
        val v = AdminParsing.overview("""{"failed":[],"sys_load":[1.25,2,3],"sys_stats":{"cpu":"cpu","ram":40,"disk":50},"storage":{"total_str":"1 TB","free_str":"500 GB","pct":50},"task_queue":{"total_active":1,"tasks":[{"id":9,"type":"remux","status":"running","label":"Task","attempts":2,"error":"","age":"now"}],"error":""},"recording_health":[{"name":"n","status":"ok","status_label":"OK","filename":"f","size_str":"1 MB","updated_age":"now","fresh":true,"viewers":2,"title":"t","category":"c","status_message":"m"}],"recent_task_errors":[{"type":"x","status":"failed","error":"bad","age":"old"}],"bans":["1.2.3.4"],"login_logs":[{"ip":"1","username":"a","success":1,"ts":12.75},{"ip":"2","username":"b","success":0,"ts":13.99}],"shares":[{"token":"z","streamer":"s","filename":"f","route":"r","created":"c","expires":"e","url":"u"}],"maintenance":{"enabled":true,"scopes":{"vod":true,"live":false,"mobile":true},"bypass_users":["a"],"updated_by":"u","updated_label":"U"},"clip_settings":{"preroll_sec":5,"postroll_sec":6,"hotkey":"h","quality":"high","include_audio":false},"backups":[{"filename":"f","size_str":"s","date_str":"d","on_disk":false}],"channels":{"archives":[{"archive":"a","sources":[{"name":"one","platform":"youtube","record":1,"live":0,"recording":true,"source_url":"url"},{"name":"two","record":0,"live":1,"recording":false,"source_url":"url2"}]}]},"files":[{"name":"n","size_bytes":4,"title":"t","description":"d"}],"links":[{"title":"t","url":"u"}],"vod_access":{"defaults":["d"],"candidates":["c"]}}""")
        assertEquals(listOf(1.25, 2.0, 3.0), v.load); assertEquals("cpu", v.cpu); assertEquals(50, v.storage?.pct)
        assertEquals(9L, v.taskQueue.tasks.single().id); assertEquals("bad", v.recentErrors.single().error)
        assertEquals(listOf(true, false), v.loginLogs.map { it.success }); assertEquals(listOf(12L, 13L), v.loginLogs.map { it.ts })
        assertEquals(listOf(true, false), v.archives.single().sources.map { it.recording })
        assertEquals(listOf(true, false), v.archives.single().sources.map { it.record }); assertEquals(listOf(false, true), v.archives.single().sources.map { it.live })
    }

    @Test fun nullAreasUseDefaults() {
        val v = AdminParsing.overview("""{"failed":["task_queue","maintenance","clip_settings","channels"],"sys_load":null,"sys_stats":null,"storage":null,"task_queue":null,"recording_health":null,"recent_task_errors":null,"bans":null,"login_logs":null,"shares":null,"maintenance":null,"clip_settings":null,"backups":null,"channels":null,"files":null,"links":null,"vod_access":null}""")
        assertEquals(listOf("task_queue", "maintenance", "clip_settings", "channels"), v.failed)
        assertTrue(v.load.isEmpty()); assertEquals("", v.cpu); assertNull(v.storage); assertEquals(0, v.taskQueue.totalActive)
        assertTrue(v.taskQueue.tasks.isEmpty())
        assertTrue(v.archives.isEmpty()); assertTrue(v.loginLogs.isEmpty())
    }

    @Test fun outcomesParseAppAndJsonFormats() {
        assertEquals(ActionOutcome(true, "X"), AdminParsing.outcome(true, """{"ok":true,"msg":"X"}"""))
        assertEquals(ActionOutcome(false, "E"), AdminParsing.outcome(true, """{"ok":false,"msg":null,"error":"E"}"""))
        assertEquals(ActionOutcome(true, null), AdminParsing.outcome(true, "not json"))
        assertEquals(ActionOutcome(false, "E"), AdminParsing.outcome(true, """{"error":"E"}"""))
    }

    @Test fun usersAndCsrfParseOptionalValues() {
        val users = AdminParsing.users("""{"users":[{"username":"a","group_id":null},{"username":"b","group_id":7}]}""")
        assertNull(users[0].groupId); assertEquals(7L, users[1].groupId)
        assertEquals("token", AdminParsing.csrfToken("""{"csrf_token":"token"}""")); assertNull(AdminParsing.csrfToken("""{"csrf_token":""}""")); assertNull(AdminParsing.csrfToken("bad"))
    }

    @Test fun serverBooleansAndSqliteIntsAreBothRead() {
        val v = AdminParsing.overview("""{"failed":[],"channels":{"archives":[{"archive":"a","sources":[{"name":"one","record":true,"live":false,"recording":1},{"name":"two","record":0,"live":1}]}]},"login_logs":[{"ip":"1","username":"a","success":true,"ts":1}],"maintenance":{"enabled":1,"scopes":{"vod":"true","live":0,"mobile":true}}}""")
        val a = v.archives.single()
        assertEquals(listOf(true, false), a.sources.map { it.record })
        assertEquals(listOf(false, true), a.sources.map { it.live })
        assertEquals(listOf(true, false), a.sources.map { it.recording })
        assertTrue(v.loginLogs.single().success)
    }

    @Test fun clipSettingsBackupsAndGroupsAreRead() {
        val v = AdminParsing.overview("""{"clip_settings":{"preroll_sec":5,"postroll_sec":6,"hotkey":"h","quality":"high","include_audio":false},"backups":[{"filename":"f","size_str":"s","date_str":"d","on_disk":false},{"filename":"g"}]}""")
        assertEquals(ClipSettings(5, 6, "h", "high", false), v.clipSettings)
        assertEquals(listOf(BackupRow("f", "s", "d", false), BackupRow("g", "", "", true)), v.backups)
        assertEquals(listOf(AdminGroup(9, "Friends", "", 3)), AdminParsing.groups("""{"ok":true,"groups":[{"id":9,"name":"Friends","description":null,"member_count":3}]}"""))
        assertTrue(AdminParsing.groups("""{"ok":true,"groups":null}""").isEmpty())
        assertEquals(ClipSettings(30, 10, "", "fast", true), AdminParsing.overview("""{"clip_settings":null}""").clipSettings)
    }
}
