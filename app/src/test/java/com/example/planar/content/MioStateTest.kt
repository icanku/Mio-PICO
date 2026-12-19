package com.example.planar.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MioStateTest {
    private val initial = MioState.demo()

    @Test
    fun demoMatchesBothDesktopSamples() {
        val studio = initial.file
        assertEquals("工作室到访量", studio.title)
        assertEquals("人次", studio.unit)
        assertEquals(32, studio.values.first())
        assertEquals(390, studio.total)
        assertEquals(86, studio.peak)
        assertEquals("周六", studio.peakLabel)

        val cafe = initial.select("cafe").file
        assertEquals("咖啡馆销量", cafe.title)
        assertEquals("杯", cafe.unit)
        assertEquals(58, cafe.values.first())
        assertEquals(461, cafe.total)
        assertEquals(87, cafe.peak)
        assertEquals("周五", cafe.peakLabel)
    }

    @Test
    fun keepsAllPeakDaysInCalendarOrderIncludingZeroWeek() {
        val tied = initial.file.copy(values = listOf(2, 4, 1, 4, 0, 0, 4))
        assertEquals("周二、周四、周日", tied.peakLabel)
        val empty = tied.copy(values = List(7) { 0 })
        assertEquals(0, empty.peak)
        assertEquals("周一、周二、周三、周四、周五、周六、周日", empty.peakLabel)
    }

    @Test
    fun rejectsInvalidWeeklyDataAndMissingSelection() {
        for (values in listOf(List(6) { 0 }, List(8) { 0 }, List(7) { -1 }, List(7) { 1_000_000 })) {
            assertThrows(IllegalArgumentException::class.java) { initial.file.copy(values = values) }
        }
        assertThrows(IllegalArgumentException::class.java) { initial.copy(selected = "unknown") }
    }

    @Test
    fun validActionsAdvanceRevisionAndDoNotMutatePreviousState() {
        assertSame(initial, initial.swap())
        val ready = initial.make()
        assertEquals(Phase.PREVIEW, initial.phase)
        assertEquals(Phase.READY, ready.phase)
        assertFalse(ready.chartLeft)
        assertEquals(1L, ready.revision)
        assertSame(ready, ready.make())
        assertSame(ready, ready.select("studio"))
        assertSame(ready, ready.select("unknown"))

        val moved = ready.swap()
        assertTrue(moved.chartLeft)
        assertEquals(2L, moved.revision)
        assertEquals(ready.copy(revision = 3), moved.swap())
        assertEquals(initial.copy(selected = "cafe", revision = 3), moved.select("cafe"))
    }

    @Test
    fun backKeepsSelectedFileButRestoresOriginalLayout() {
        val cafe = initial.select("cafe")
        assertEquals(cafe.copy(revision = 4), cafe.make().swap().back())
    }

    @Test
    fun desktopSavedStateSurvivesMovingAndClearsOnSelectionOrReset() {
        val saved = initial.copy(selected = "cafe", phase = Phase.SAVED, savedName = "chart.svg", revision = 7)
        assertSame(saved, saved.make())
        assertSame(saved, saved.select("cafe"))
        val moved = saved.swap()
        assertEquals("chart.svg", moved.savedName)
        assertEquals(Phase.SAVED, moved.phase)
        assertEquals(initial.copy(revision = 9), moved.select("studio"))
        assertEquals(initial.copy(revision = 9), moved.reset())
    }
}
