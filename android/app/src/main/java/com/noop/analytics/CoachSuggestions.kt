package com.noop.analytics

import com.noop.data.DailyMetric

// CoachSuggestions.kt — contextual coaching prompt chips derived from the user's own bands.
//
// The same inputs select the same questions as the Swift twin. Android resolves the prompts
// against its own string resources.

object CoachSuggestions {

    enum class Prompt {
        RECOVERY_TREND, TODAY_TRAINING, ANALYSE_SLEEP, RUN_DOWN,
        ACTIVE_RECOVERY, QUALITY_SESSION, PUSH_TODAY,
        HRV_DOWN, POOR_SLEEP, HIGH_EFFORT,
    }

    /** The stable generic set used when there is no usable data for today. */
    val fallback: List<Prompt> = listOf(
        Prompt.RECOVERY_TREND,
        Prompt.TODAY_TRAINING,
        Prompt.ANALYSE_SLEEP,
        Prompt.RUN_DOWN,
    )

    /** A stable generic prompt always appended as the last chip so there is a consistent entry point
     *  even when the contextual chips already cover the user's situation. */
    private val stableGeneric = Prompt.ANALYSE_SLEEP

    // Charge band cutoffs (mirror the autoregulation bands in the coach system prompt).
    private const val CHARGE_RED_CUTOFF = 34.0
    private const val CHARGE_GREEN_CUTOFF = 67.0
    /** HRV "trending down": today's HRV below 85% of the trailing-30-day baseline (excluding today). */
    private const val HRV_DOWN_RATIO = 0.85
    /** Sleep "poor night": under 6h (360 min). */
    private const val POOR_SLEEP_MIN = 360.0
    /** "Already loaded" cutoff, on WHOOP's 0–21 axis. Compared through
     *  [StrainScorer.effortValueFromWhoopStrain] because stored Effort is 0–100; kept a `const val`
     *  literal so both platforms hold the same number. */
    private const val HIGH_STRAIN = 14.0
    /** Max chips surfaced. */
    private const val MAX_CHIPS = 4

    /**
     * Build 2–4 contextual prompt chips from today's bands, falling back to [fallback] when there is
     * no usable data. [recent] is oldest→newest and is used for the trailing-30-day HRV baseline.
     */
    fun suggestions(today: DailyMetric?, recent: List<DailyMetric>): List<Prompt> {
        if (today == null) return fallback
        val charge = today.recovery
        val hrv = today.avgHrv
        val sleep = today.totalSleepMin
        val strain = today.strain
        // No usable signal at all → generic fallback.
        if (charge == null && hrv == null && sleep == null && strain == null) return fallback

        val chips = mutableListOf<Prompt>()

        // 1. Charge band → one readiness prescription chip.
        if (charge != null) {
            chips += when {
                charge < CHARGE_RED_CUTOFF -> Prompt.ACTIVE_RECOVERY
                charge < CHARGE_GREEN_CUTOFF -> Prompt.QUALITY_SESSION
                else -> Prompt.PUSH_TODAY
            }
        }

        // 2. HRV trending down vs trailing-30-day baseline (excluding today).
        if (hrv != null) {
            val baseline = hrvBaseline(recent, excluding = today.day)
            if (baseline != null && baseline > 0 && hrv < HRV_DOWN_RATIO * baseline) {
                chips += Prompt.HRV_DOWN
            }
        }

        // 3. Poor sleep (< 6h).
        if (sleep != null && sleep < POOR_SLEEP_MIN) {
                chips += Prompt.POOR_SLEEP
        }

        // 4. Already a high-strain day.
        if (strain != null && strain >= StrainScorer.effortValueFromWhoopStrain(HIGH_STRAIN)) {
                chips += Prompt.HIGH_EFFORT
        }

        // Signals present but none of the band conditions fired → generic fallback (avoids a lone
        // stable chip when there's nothing contextual to say).
        if (chips.isEmpty()) return fallback
        // Cap the CONTEXTUAL chips at MAX_CHIPS−1 so the stable generic always survives as the last
        // chip (a consistent entry point), then append it. Total never exceeds MAX_CHIPS.
        return chips.take(MAX_CHIPS - 1) + stableGeneric
    }

    /** Mean of [avgHrv] over the trailing 30 days of [recent], excluding [excludingDay].
     *  Returns null when no qualifying night has an HRV value. Pure; byte-twin of the Swift helper. */
    private fun hrvBaseline(recent: List<DailyMetric>, excluding: String): Double? {
        val values = recent.takeLast(30).filter { it.day != excluding }
            .mapNotNull { it.avgHrv }
        if (values.isEmpty()) return null
        return values.sum() / values.size
    }
}
