package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import com.noop.data.RespSample
import com.noop.data.RrInterval

/** Choose supplemental sessions using the motion available inside each cardiac candidate. */
internal object SleepFallback {
    /** Reconcile motion-derived sessions with device hypnograms and cardiac fallback fragments. */
    fun reconcile(detected: List<DetectedSleep>, provided: List<DetectedSleep>): List<DetectedSleep> {
        fun overlaps(a: DetectedSleep, b: DetectedSleep) = a.start < b.end && b.start < a.end
        fun contains(a: DetectedSleep, b: DetectedSleep) = a.start <= b.start && b.end <= a.end

        // A fallback fragment can confirm part of a longer motion-derived night. Replace
        // it only if the entire night can survive, including any other overlapping inputs.
        val motionNights = detected.filter { night ->
            !night.hrOnly && provided.none { other ->
                overlaps(night, other) && (!other.hrOnly || !contains(night, other))
            }
        }
        val keptProvided = provided.filterNot { it.hrOnly && motionNights.any { night -> contains(night, it) } }
        return detected.filter { night -> keptProvided.none { overlaps(night, it) } } + keptProvided
    }

    suspend fun forWindow(
        day: String,
        hr: List<HrSample>,
        rr: List<RrInterval>,
        resp: List<RespSample>,
        gravity: List<GravitySample>,
        wristOff: List<Pair<Long, Long>>,
        useStored: Boolean,
        trace: (String) -> Unit,
        loadStored: suspend () -> List<DetectedSleep>,
    ): List<DetectedSleep> {
        // All candidates start on minute boundaries and last at least minSleepMin. If the
        // entire HR window is missing at most half that many motion minutes, every candidate
        // meets the per-window floor below. Skip both the database read and cardiac detection.
        if (gravity.size >= 2 && hr.isNotEmpty() && hr.last().ts - hr.first().ts >= SleepStager.minSleepMin * 60L) {
            var nextMinute = hr.first().ts / 60
            val lastMinute = hr.last().ts / 60
            val allowance = SleepStager.minSleepMin / 2
            var missing = 0L
            for (g in gravity) {
                val minute = g.ts / 60
                if (minute < nextMinute) continue
                if (minute > lastMinute) break
                missing += minute - nextMinute
                nextMinute = minute + 1
                if (missing > allowance) break
            }
            if (missing + lastMinute + 1 - nextMinute <= allowance) return emptyList()
        }

        val stored = loadStored()
        val reason = when {
            gravity.isNotEmpty() -> "partial-motion"
            stored.isEmpty() -> "no-motion-no-hypnogram"
            else -> "check-uncovered-windows"
        }
        trace(SleepStagerTrace.hrOnlyGateLine(day, true, reason, gravity.size, stored.size))
        val inferred = SleepStager.hrOnlySessions(day, hr, rr, resp, gravity = gravity, wristOff = wristOff, eligible = { p ->
            stored.none { it.start < p.end && it.end > p.start } && !hasMotionCoverage(gravity, p)
        }, traceSink = trace)
        return if (useStored) stored + inferred else inferred
    }

    // Reuse the healer's one-observation-per-two-minutes floor, counting occupied minutes so
    // a burst outside the night or a handful of densely sampled seconds cannot veto the fallback.
    private fun hasMotionCoverage(gravity: List<GravitySample>, p: SleepStager.Period): Boolean {
        val required = maxOf(20L, (p.end - p.start) / 120L)
        var minutes = 0
        var lastMinute = Long.MIN_VALUE
        for (g in gravity) {
            if (g.ts < p.start) continue
            if (g.ts >= p.end) break
            val minute = g.ts / 60
            if (minute != lastMinute) {
                lastMinute = minute
                if (++minutes >= required) return true
            }
        }
        return false
    }
}
