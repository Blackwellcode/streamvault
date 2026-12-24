package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod

class ResumeMetaTest {

    private val prefs = FakeSharedPreferences()
    private val meta = ResumeMeta(prefs, logError = { _, _ -> })

    private fun vod(name: String, title: String = name) = Vod(
        channel = "k", name = name, title = title, category = "WoW", durationSec = 100, recordedTs = 7,
        sizeBytes = null, thumbUrl = "t", mediaUrl = "m", chatUrl = "c",
    )

    @Test
    fun roundTripKeepsAllFields() {
        val a = vod("a")
        val b = vod("b").copy(sizeBytes = 42L)

        meta.put(a, 1)
        meta.put(b, 2)

        assertEquals(setOf(a, b), meta.all().toSet())
    }

    @Test
    fun brokenEntriesAreSkipped() {
        prefs.values["k/x"] = "broken"
        prefs.values["k/y"] = "{}"
        meta.put(vod("a"), 1)

        assertEquals(listOf(vod("a")), meta.all())
    }

    @Test
    fun oldestEntryFallsOut() {
        for (i in 1..ResumeMeta.MAX_ENTRIES + 1) meta.put(vod("v$i"), i.toLong())

        val names = meta.all().map { it.name }
        assertEquals(ResumeMeta.MAX_ENTRIES, names.size)
        assertEquals(false, "v1" in names)
    }

    @Test
    fun resumeVodsFiltersSortsAndPrefersRecent() {
        val progress = mapOf("a" to 0.5f, "b" to 0.5f, "new" to 0.01f, "done" to 0.98f)
        val savedAt = mapOf("a" to 1L, "b" to 2L)

        val result = resumeVods(
            recent = listOf(vod("a", title = "current"), vod("new"), vod("done"), vod("never")),
            remembered = listOf(vod("a", title = "old"), vod("b")),
            progressOf = { progress[it.name] },
            savedAt = { savedAt[it.name] ?: 0L },
        )

        assertEquals(listOf("b", "current"), result.map { it.title })
    }

    @Test
    fun resumeVodsRespectsLimit() {
        val many = (1..20).map { vod("v$it") }

        assertEquals(3, resumeVods(many, emptyList(), { 0.5f }, { 0L }, limit = 3).size)
    }
}
