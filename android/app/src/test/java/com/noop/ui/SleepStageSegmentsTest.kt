package com.noop.ui

import com.noop.data.SleepSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [parsePersistedSegments], the pure helper behind the Sleep hero's real
 * hypnogram. Only the verbatim on-device segments array ([{start,end,stage}]) parses; both
 * imported minutes shapes fall through to null so imported nights keep the synthesized fallback.
 */
class SleepStageSegmentsTest {

    @Test
    fun parsesStagerSegmentsArray() {
        val json = """[
            {"start":1000,"end":1900,"stage":"light"},
            {"start":1900,"end":3700,"stage":"deep"},
            {"start":3700,"end":4000,"stage":"wake"}
        ]"""
        val segs = parsePersistedSegments(json)!!
        assertEquals(3, segs.size)
        assertEquals("deep", segs[1].stage)
        assertEquals(1800L, segs[1].end - segs[1].start)
    }

    @Test
    fun minutesDictReturnsNull() {
        assertNull(parsePersistedSegments("""{"light":210,"deep":80,"rem":95,"awake":25}"""))
    }

    @Test
    fun importedStageMinArrayReturnsNull() {
        assertNull(parsePersistedSegments("""[{"stage":"light","min":210.0},{"stage":"deep","min":80.0}]"""))
    }

    @Test
    fun singleSegmentReturnsNull() {
        assertNull(parsePersistedSegments("""[{"start":1000,"end":2000,"stage":"light"}]"""))
    }

    @Test
    fun garbageReturnsNull() {
        assertNull(parsePersistedSegments("not json"))
        assertNull(parsePersistedSegments(null))
        assertNull(parsePersistedSegments(""))
    }

    @Test
    fun twoSessionsShareTheClockWithoutDrawingOrCountingTheGap() {
        val first = SleepSession("test", 100, 1600, stagesJSON = """[
            {"start":100,"end":1300,"stage":"light"},
            {"start":1300,"end":1600,"stage":"wake"}
        ]""", startTsAdjusted = 400)
        val second = SleepSession("test", 2200, 2800, stagesJSON = """[
            {"start":2200,"end":2800,"stage":"deep"}
        ]""")
        val timeline = checkNotNull(sleepDayTimeline(listOf(second, first)))
        assertEquals(400L, timeline.start)
        assertEquals(2800L, timeline.end)
        assertEquals(30.0, timeline.inBedMinutes, 0.001)
        assertEquals(25.0, timeline.stages.asleep, 0.001)
        assertEquals(5.0, timeline.stages.awake, 0.001)
        assertEquals(mapOf(100L to 15.0, 2200L to 10.0), timeline.asleepMinutesByStart)

        val intervals = timedStageIntervals(timeline.segments, timeline.start.toDouble(), 90.0)
        assertEquals(listOf(0.0, 900.0, 1800.0), intervals.map { it.startSec })
        assertEquals("", scrubHitAt(62.5f, 100f, intervals, timeline.start.toDouble(), 2400.0)?.stage)
        assertTrue(intervals.none { it.startSec < 1800 && it.endSec > 1200 })
    }

    @Test
    fun theMainNightChartLeavesLongGapsBlankEvenWhenTheSelectorGroupsBothSessions() {
        fun block(start: Long, end: Long) = SleepSession("test", start, end,
            stagesJSON = """[{"start":$start,"end":$end,"stage":"light"}]""")
        val first = block(100, 7300)
        val shortGap = block(7300 + 59 * 60, 20_000)
        assertNull(sleepDayChartTimeline(listOf(first, shortGap), emptyList()))

        for (gapMinutes in listOf(60L, 75L, 89L)) {
            val second = block(7300 + gapMinutes * 60, 20_000)
            val timeline = checkNotNull(sleepDayChartTimeline(listOf(first, second), emptyList()))
            val intervals = timedStageIntervals(timeline.segments, timeline.start.toDouble(), 90.0)
            assertTrue(intervals.none { it.startSec < second.startTs - timeline.start && it.endSec > first.endTs - timeline.start })
            assertEquals((first.endTs - first.startTs + second.endTs - second.startTs) / 60.0, timeline.stages.asleep, 0.001)
        }
    }
}
