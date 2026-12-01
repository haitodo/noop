package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepObservationCoverageTest {
    private val start = 20_000L * 86_400
    private val end = start + 3 * 3600
    private val profile = UserProfile(weightKg = 75.0, heightCm = 178.0, age = 30.0, sex = "male")

    private fun hr(t: Long, bpm: Int = 60) = HrSample("synthetic", t, bpm)
    private fun grav(t: Long, x: Double = 0.0) = GravitySample("synthetic", t, x, 0.0, 1.0)

    @Test fun separatedHeartRateBurstsCannotFormANight() {
        for (gap in listOf(60, 180, 360, 480)) {
            val hr = (0L until 600 step 5).flatMap { t ->
                listOf(hr(start + t), hr(start + 600 + gap * 60 + t))
            }
            assertTrue("gap=$gap", SleepStager.hrOnlySessions("synthetic", hr, emptyList(), emptyList()).isEmpty())
        }
    }

    @Test fun unobservedEpochsDoNotContributeToDailyOrStoredSleep() {
        val seconds = start..end step 5
        for (gapMinutes in listOf(0, 10, 30, 50, 70)) {
            val from = start + 3600
            val to = from + gapMinutes * 60
            val recorded = seconds.filterNot { it in from until to }
            val result = AnalyticsEngine.analyzeDay(day = AnalyticsEngine.dayString(start), profile = profile,
                hr = recorded.map { hr(it) }, gravity = recorded.map { grav(it) }, useSleepStagerV2 = true)
            val session = result.sleepSessions.single()
            assertTrue(session.stages.none { gapMinutes > 0 && it.start < to && from < it.end })
            assertEquals(180.0 - gapMinutes, result.daily.totalSleepMin!!, 1e-9)
            assertEquals((180.0 - gapMinutes) / 180, result.daily.efficiency!!, 1e-9)
            val json = AnalyticsEngine.encodeStages(session.stages)
            val stored = SleepStageTotals.minutes(json)!!
            assertEquals(result.daily.totalSleepMin!!, stored.asleep, 1e-9)
            assertEquals(0.0, stored.awake, 1e-9)
            val edited = SleepStageTotals.dailyAggregateHonoringEdits(
                listOf(start to json), mapOf(start to json), onsetByStart = mapOf(start to start),
                endByStart = mapOf(start to end),
            )!!.sleep
            assertEquals(stored.asleep, edited.totalSleepMin, 1e-9)
            assertEquals(result.daily.efficiency!!, edited.efficiency, 1e-9)
        }
    }

    @Test fun offWristIntervalsAreExcludedEvenWithMotionAndHeartRate() {
        val hr = (start..end step 5).map { hr(it) }
        val grav = (start..end step 5).map { grav(it) }
        for (minutes in listOf(30, 50, 90)) {
            val from = start + 3607
            val to = from + minutes * 60
            // Unaligned edges, overlapping and unordered events.
            val off = listOf((from + 15) to to, from to (from + 30))
            for (v2 in listOf(false, true)) {
                val session = SleepStager.detectSleep(hr = hr, gravity = grav, wristOff = off,
                    useSleepStagerV2 = v2).single()
                assertTrue(session.stages.none { it.start < to && from < it.end })
                assertEquals(end - start - minutes * 60, session.stages.sumOf { it.end - it.start })
                val healed = SleepStageHealer.restageFromSamples(start, end, grav, hr, emptyList(), emptyList(),
                    useExperimentalSleepV2 = v2, wristOff = off)
                assertEquals(session.stages, AnalyticsEngine.decodeStages(healed))
            }
            val cardiac = SleepStager.hrOnlySessions("synthetic", hr, emptyList(), emptyList(), wristOff = off).single()
            assertTrue(cardiac.stages.none { it.start < to && from < it.end })
        }
    }

    @Test fun anObservationOnTheEpochBoundarySurvivesAnHrDropout() {
        val last = start + 3600
        val resumes = last + 1800
        val hr = (start..end step 5).filter { it <= last || it >= resumes }.map { hr(it) }
        val gravity = (start..end step 5).map { grav(it) }
        val session = SleepStager.detectSleep(hr = hr, gravity = gravity, useSleepStagerV2 = true).single()
        assertTrue(session.stages.any { it.start <= last && it.end == last + 30 })
        assertTrue(session.stages.none { it.start < resumes && it.end > last + 30 })
    }

    @Test fun bothStagersLeaveTheUnobservedTailEmpty() {
        val gravity = listOf(grav(start), grav(end))
        val v1 = SleepStager.stageSession(start, end, gravity, emptyList(), emptyList(), emptyList())
        val v2 = SleepStagerV2.stageSession(start, end, gravity, emptyList(), emptyList(), emptyList())
        for (stages in listOf(v1, v2)) {
            assertEquals(start, stages.single().start)
            assertEquals(start + 30, stages.single().end)
        }
    }

    @Test fun bandCorrectionPreservesUnobservedTimeAndUnalignedEdges() {
        val stages = listOf(
            StageSegment(start, start + 30, "light"),
            StageSegment(start + 77, start + 111, "wake"),
            StageSegment(start + 150, start + 180, "light"),
        )
        val corrected = SleepStager.applyBandStateWakeVeto(stages, start, start + 180,
            listOf(start to SleepStager.bandStateAsleep), enabled = true)
        assertEquals(stages.map { it.copy(stage = "light") }, corrected)
    }

    @Test fun aCoarseMotionStreamDoesNotSuppressWake() {
        val active = 3600 until 5400
        val hr = (0 until 10800 step 5).map { t ->
            hr(start + t, if (t in active) 90 + t % 17 else 60 + t % 3)
        }
        for (cadence in listOf(1, 5, 30, 60)) {
            val gravity = (0 until 10800 step cadence).map { t ->
                val x = if (t in active) {
                    if (t / 7 % 2 == 0) 0.65 else -0.65
                } else 0.0001 * (t % 3)
                grav(start + t, x)
            }
            val stages = SleepStagerV2.stageSession(start, end, gravity, hr, emptyList(), emptyList())
            val wake = stages.filter { it.stage == "wake" }.sumOf {
                (minOf(it.end, start + 5400) - maxOf(it.start, start + 3600)).coerceAtLeast(0)
            }
            assertEquals("motion every $cadence seconds", 1800L, wake)
            assertEquals(cadence >= 30, SleepStagerV2.hasSparseEpochMotion(start, end, gravity))
            assertEquals(cadence >= 30, SleepStagerV2.hasSparseEpochMotion(start, end, gravity.shuffled(kotlin.random.Random(42))))
        }
    }
}
