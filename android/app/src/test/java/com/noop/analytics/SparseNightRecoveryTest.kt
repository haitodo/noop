package com.noop.analytics

import com.noop.analytics.SleepStager.Period
import com.noop.data.GravitySample
import com.noop.data.HrSample
import org.junit.Assert.*
import org.junit.Test

class SparseNightRecoveryTest {
    private val bursts = (0L..5L).map { k -> Period("sleep", k * 1800, k * 1800 + 479) }
    private val seed = Period("sleep", bursts[2].start, bursts.last().end)
    private val motion = bursts.flatMap { block ->
        (block.start..block.end step 5).map { GravitySample("strap", it, 0.0, 0.0, 1.0) }
    }
    private val pulse = (0..seed.end step 5).map { HrSample("strap", it, if (it < seed.start) 85 else 68) }
    private fun recover(
        seeds: List<Period> = listOf(seed), hr: List<HrSample> = pulse, off: List<Pair<Long, Long>> = emptyList(),
        offset: Long = 0L, observed: List<Period> = bursts,
    ) = SparseNightRecovery.extend(seeds, bursts, observed, motion, hr, off, 70.0, offset)

    @Test fun repeatedQuietBurstsCanExtendAnExistingNightWithElevatedPulse() {
        assertEquals(Period("sleep", bursts.first().start, seed.end), recover()[seed])
        assertTrue(recover(seeds = emptyList()).isEmpty())
        assertTrue(recover(hr = pulse.map { it.copy(bpm = 130) }).isEmpty())
        assertTrue(recover(off = listOf(1200L to 1500L)).isEmpty())
        assertTrue(recover(offset = 12 * 3600L).isEmpty())
    }

    @Test fun neitherMissingPulseNorObservedActivityBridgesTwoSides() {
        val missing = recover(hr = pulse.filterNot { it.ts in 2400..2700 })
        assertFalse(missing[seed]?.start == bursts.first().start)
        val active = bursts.toMutableList().apply { this[1] = this[1].copy(stage = "active") }
        assertFalse(recover(observed = active)[seed]?.start == bursts.first().start)
    }

    @Test fun shortPulseSpikesDoNotPunchHolesInSleep() {
        val p = Period("sleep", 0, 3600)
        val g = listOf(GravitySample("", 0, 0.0, 0.0, 1.0), GravitySample("", 3600, 0.0, 0.0, 1.0))
        fun exclusions(high: LongRange, missing: LongRange = LongRange.EMPTY): List<Pair<Long, Long>> {
            val hr = (0L until 3600 step 5).filterNot { it in missing }
                .map { HrSample("", it, if (it in high) 85 else 60) }
            return SparseNightRecovery.unsupportedInGaps(p, g, hr, 70.0)
        }
        assertTrue(exclusions(1200L until 1320).isEmpty())
        assertEquals(listOf(1200L to 2160L), exclusions(1200L until 2160))
        assertTrue(exclusions(1200L until 2160, 1680L until 1740).isEmpty())
        assertTrue(exclusions(0L until 3600).isEmpty())
    }

    @Test fun aMotionGapCanOnlyBoostRemToTheExtentSupportedByTheMeasuredSignals() {
        assertEquals(0.75, SleepStagerV2.remClockBonus(0.75, -0.5, false), 0.0)
        assertEquals(0.0, SleepStagerV2.remClockBonus(0.75, -0.5, true), 0.0)
        assertEquals(0.2, SleepStagerV2.remClockBonus(0.75, 0.2, true), 0.0)
        assertEquals(0.75, SleepStagerV2.remClockBonus(0.75, 1.5, true), 0.0)
    }
}
