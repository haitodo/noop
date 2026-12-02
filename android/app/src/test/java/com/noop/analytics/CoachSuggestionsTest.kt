package com.noop.analytics

import com.noop.data.DailyMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the selected coaching questions and their order for the same data bands as Swift. */
class CoachSuggestionsTest {

    private val fallback = CoachSuggestions.fallback

    /** Build a DailyMetric with only the fields the chip logic reads, everything else null. */
    private fun metric(
        day: Int, recovery: Double? = null, hrv: Double? = null,
        sleepMin: Double? = null, strain: Double? = null,
    ): DailyMetric = DailyMetric(
        deviceId = "",
        day = "%04d-01-%02d".format(2026, day),
        totalSleepMin = sleepMin,
        efficiency = null, deepMin = null, remMin = null, lightMin = null, disturbances = null,
        restingHr = null, avgHrv = hrv, recovery = recovery, strain = strain, exerciseCount = null,
        spo2Pct = null, skinTempDevC = null, respRateBpm = null, steps = null, activeKcalEst = null,
        spo2Red = null, spo2Ir = null,
    )

    // MARK: - No-data fallback

    @Test fun nilTodayReturnsFallback() {
        assertEquals(fallback, CoachSuggestions.suggestions(null, emptyList()))
    }

    @Test fun allNullFieldsReturnsFallback() {
        val today = metric(day = 10) // all four signals null
        assertEquals(fallback, CoachSuggestions.suggestions(today, emptyList()))
    }

    // MARK: - Charge bands

    @Test fun lowChargeActiveRecoveryChip() {
        val today = metric(day = 10, recovery = 20.0)
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertEquals(CoachSuggestions.Prompt.ACTIVE_RECOVERY, chips.first())
        assertEquals(CoachSuggestions.Prompt.ANALYSE_SLEEP, chips.last())
        assertTrue(chips.size in 2..4)
    }

    @Test fun midChargeQualityOverVolumeChip() {
        val today = metric(day = 10, recovery = 50.0)
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertEquals(CoachSuggestions.Prompt.QUALITY_SESSION, chips.first())
    }

    @Test fun highChargeGreenLightChip() {
        val today = metric(day = 10, recovery = 90.0)
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertEquals(CoachSuggestions.Prompt.PUSH_TODAY, chips.first())
    }

    @Test fun chargeBoundary34IsMidBand() {
        val today = metric(day = 10, recovery = 34.0)
        assertEquals(
            CoachSuggestions.Prompt.QUALITY_SESSION,
            CoachSuggestions.suggestions(today, emptyList()).first(),
        )
    }

    @Test fun chargeBoundary67IsGreenBand() {
        val today = metric(day = 10, recovery = 67.0)
        assertEquals(
            CoachSuggestions.Prompt.PUSH_TODAY,
            CoachSuggestions.suggestions(today, emptyList()).first(),
        )
    }

    // MARK: - HRV trending down

    @Test fun hrvBelowBaselineAddsDownChip() {
        // 30 days of HRV ~60, then today at 45 (< 0.85 * 60 = 51).
        val recent = (1..30).map { metric(day = it, hrv = 60.0) }
        val today = metric(day = 31, recovery = 70.0, hrv = 45.0)
        val chips = CoachSuggestions.suggestions(today, recent)
        assertTrue(chips.contains(CoachSuggestions.Prompt.HRV_DOWN))
    }

    @Test fun hrvAtBaselineDoesNotAddDownChip() {
        val recent = (1..30).map { metric(day = it, hrv = 60.0) }
        val today = metric(day = 31, recovery = 70.0, hrv = 60.0)
        val chips = CoachSuggestions.suggestions(today, recent)
        assertFalse(chips.contains(CoachSuggestions.Prompt.HRV_DOWN))
    }

    @Test fun hrvBaselineExcludesToday() {
        // Today is in `recent` too; it must be excluded from the baseline so a single low day can
        // still register as "down" against the prior baseline.
        val recent = (1..30).map { metric(day = it, hrv = 60.0) } + metric(day = 31, recovery = 70.0, hrv = 45.0)
        val today = metric(day = 31, recovery = 70.0, hrv = 45.0)
        val chips = CoachSuggestions.suggestions(today, recent)
        assertTrue(chips.contains(CoachSuggestions.Prompt.HRV_DOWN))
    }

    // MARK: - Poor sleep

    @Test fun poorSleepAddsRecoverChip() {
        val today = metric(day = 10, recovery = 70.0, sleepMin = 300.0) // 5h
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertTrue(chips.contains(CoachSuggestions.Prompt.POOR_SLEEP))
    }

    @Test fun sixHoursIsNotPoor() {
        val today = metric(day = 10, recovery = 70.0, sleepMin = 360.0) // exactly 6h
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertFalse(chips.contains(CoachSuggestions.Prompt.POOR_SLEEP))
    }

    // MARK: - High strain

    @Test fun highStrainAddsLoadedChip() {
        val today = metric(day = 10, recovery = 70.0, strain = 70.0)
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertTrue(chips.contains(CoachSuggestions.Prompt.HIGH_EFFORT))
    }

    @Test fun strainBelowMappedWhoop14DoesNotAddLoadedChip() {
        val today = metric(day = 10, recovery = 70.0, strain = 60.0)
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertFalse(chips.contains(CoachSuggestions.Prompt.HIGH_EFFORT))
    }

    @Test fun mappedWhoop14IsTheHighStrainBoundary() {
        val boundary = StrainScorer.effortValueFromWhoopStrain(14.0)
        val atBoundary = CoachSuggestions.suggestions(
            metric(day = 10, recovery = 70.0, strain = boundary),
            emptyList(),
        )
        val belowBoundary = CoachSuggestions.suggestions(
            metric(day = 10, recovery = 70.0, strain = Math.nextDown(boundary)),
            emptyList(),
        )
        assertTrue(atBoundary.contains(CoachSuggestions.Prompt.HIGH_EFFORT))
        assertFalse(belowBoundary.contains(CoachSuggestions.Prompt.HIGH_EFFORT))
    }

    // MARK: - Cap + stable generic

    @Test fun allSignalsFireCapsAtFour() {
        val recent = (1..30).map { metric(day = it, hrv = 60.0) }
        val today = metric(day = 31, recovery = 20.0, hrv = 40.0, sleepMin = 300.0, strain = 70.0)
        val chips = CoachSuggestions.suggestions(today, recent)
        // charge + hrv + sleep + strain + stable generic = 5 candidates → capped at 4.
        assertEquals(4, chips.size)
        // The stable generic is appended last; with the cap at 4, it is the 4th element (the 5th
        // candidate, the strain chip, is dropped). Charge is first.
        assertEquals(CoachSuggestions.Prompt.ACTIVE_RECOVERY, chips.first())
        assertEquals(CoachSuggestions.Prompt.ANALYSE_SLEEP, chips.last())
    }

    @Test fun chargeOnlyYieldsChargeAndGeneric() {
        val today = metric(day = 10, recovery = 90.0)
        val chips = CoachSuggestions.suggestions(today, emptyList())
        assertEquals(listOf(CoachSuggestions.Prompt.PUSH_TODAY, CoachSuggestions.Prompt.ANALYSE_SLEEP), chips)
    }

    // MARK: - Byte-identity of the fallback list

    @Test fun fallbackListIsCanonical() {
        assertEquals(
            listOf(
                CoachSuggestions.Prompt.RECOVERY_TREND,
                CoachSuggestions.Prompt.TODAY_TRAINING,
                CoachSuggestions.Prompt.ANALYSE_SLEEP,
                CoachSuggestions.Prompt.RUN_DOWN,
            ),
            fallback,
        )
    }
}
