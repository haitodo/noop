package com.noop.analytics

import com.noop.data.DailyMetric
import com.noop.data.GravitySample
import com.noop.data.HrSample
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import com.noop.data.MetricSeriesRow
import com.noop.data.ScoreInputProvenanceRow
import org.junit.Assert.*
import org.junit.Test

class SleepWearHistoryWindowTest {
    @Test fun retiringAnOldSessionRequiresItsOriginalMotionAndObservedWearTime() {
        val g = (0L..3600 step 5).map { GravitySample("strap", it, (it % 3) * 0.01, 0.0, 1.0) }
        val hr = (0L..3600 step 30).map { HrSample("strap", it, 65) }
        val motion = WhoopRepository.encodeDoubleArray(SleepStager.sessionEpochMotion(0, 3600, g))
        val old = SleepSession("strap-noop", 0, 3600, motionJSON = motion, stagingSparse = true)
        val partial = hr.filterNot { it.ts in 1200 until 2400 }
        assertTrue(IntelligencePersistence.canRescoreMotionSession(old, hr, g, emptyList()))
        assertFalse(IntelligencePersistence.canRescoreMotionSession(old, partial, g, emptyList()))
        assertTrue(IntelligencePersistence.canRescoreMotionSession(old, partial, g, listOf(1200L to 2400L)))
        assertFalse(IntelligencePersistence.canRescoreMotionSession(old, hr, g.filterNot { it.ts in 500..900 }, emptyList()))
        assertFalse(IntelligencePersistence.canRescoreMotionSession(old.copy(userEdited = true), hr, g, emptyList()))
    }

    @Test fun eitherPendingFlagSchedulesTheSharedRepairOnce() {
        assertTrue(IntelligencePersistence.historyRepairIsPending(effortDone = false, sleepWearDone = false))
        assertTrue(IntelligencePersistence.historyRepairIsPending(effortDone = true, sleepWearDone = false))
        assertTrue(IntelligencePersistence.historyRepairIsPending(effortDone = false, sleepWearDone = true))
        assertFalse(IntelligencePersistence.historyRepairIsPending(effortDone = true, sleepWearDone = true))
    }

    @Test fun repairNeverWidensWritesAcrossUnscoredHistory() {
        val source = "test-noop"
        val days = listOf("2024-02-01", "2024-04-01")
        val window = IntelligencePersistence.ComputedWindow(
            deviceId = source, from = "2020-01-01", to = "2026-01-01",
            dailies = days.reversed().map { DailyMetric(source, it, totalSleepMin = 400.0) },
            metricRows = (days + "2024-03-01").map { MetricSeriesRow(source, it, "sleep_performance", 80.0) },
            provenance = days.map { ScoreInputProvenanceRow(source, it, "recovery", "test") },
            markerSourceIds = listOf(source, "test"),
        )
        val writes = IntelligencePersistence.byScoredDay(window)
        assertEquals(days, writes.map { it.from })
        for (write in writes) {
            assertEquals(write.from, write.to)
            assertTrue(write.dailies.all { it.day == write.from })
            assertTrue(write.metricRows.all { it.day == write.from })
            assertTrue(write.provenance.all { it.day == write.from })
            assertEquals(window.markerSourceIds, write.markerSourceIds)
        }
        assertTrue(writes.none { "2024-03-01" in it.from..it.to })
        assertTrue(IntelligencePersistence.byScoredDay(window.copy(dailies = emptyList())).isEmpty())
    }
}
