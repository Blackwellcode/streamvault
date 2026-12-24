package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.admin.TaskRow
import org.junit.Test
import org.junit.Assert.assertEquals

class AdminTaskListTest {
    private fun task(id: Long, status: String) = TaskRow(id, "remux", status, "", 1, "", "")

    @Test
    fun statusIsTranslatedAndUnknownStays() {
        assertEquals("done", taskStatusLabel("completed"))
        assertEquals("running", taskStatusLabel("RUNNING"))
        assertEquals("waiting", taskStatusLabel("queued"))
        assertEquals("Error", taskStatusLabel("failed"))
        assertEquals("cancelled", taskStatusLabel("canceled"))
        assertEquals("strange", taskStatusLabel("strange"))
    }

    @Test
    fun activeTasksStayVisibleInLongList() {
        val tasks = (1L..20L).map { task(it, "completed") } + task(21, "running")
        assertEquals(listOf(21L) + (1L..11L), visibleTasks(tasks).map { it.id })
    }

    @Test
    fun waitingTasksComeBeforeFinishedOnes() {
        val tasks = listOf(task(1, "completed"), task(2, "cancelled"), task(3, "queued"), task(4, "running"))
        assertEquals(listOf(3L, 4L, 1L, 2L), visibleTasks(tasks).map { it.id })
    }

    @Test
    fun taskRowNamesItsKindAndDropsTheRepeatedChannel() {
        fun file(label: String) = taskFile(TaskRow(1, "thumbnail", "completed", label, 1, "", ""))
        assertEquals("Thumbnail", taskTypeLabel("thumbnail"))
        assertEquals("Conversion", taskTypeLabel("remux_vod"))
        assertEquals("New kind", taskTypeLabel("new_kind"))
        assertEquals("lunarlab_tw_2026.mp4", file("lunarlab / lunarlab_tw_2026.mp4"))
        assertEquals("pixelharbor_tw_2026.mp4", file("pixelharbor / pixelharbor_tw_2026.mp4"))
        assertEquals("clips / lunarlabClip.mp4", file("clips / lunarlabClip.mp4"))
        assertEquals("without channel", file("without channel"))
    }
}
