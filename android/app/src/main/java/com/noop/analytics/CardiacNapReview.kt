package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrRow

/** Propose a bounded daytime rest interval for human review when the motion stream is absent. */
internal object CardiacNapReview {
    private const val binSeconds = 5 * 60L
    private const val precedingBins = 6

    private data class Pulse(val median: Int, val spread: Int) {
        fun settledNear(mean: Int, margin: Int) = spread <= margin && kotlin.math.abs(median - mean) <= margin
    }

    private data class Bin(val start: Long, val pulse: Pulse, val steady: Boolean, val minutes: List<Pulse>)

    private fun pulse(rows: List<HrRow>): Pulse {
        val bpm = rows.map { it.bpm }.sorted()
        return Pulse(bpm[bpm.size / 2], bpm[bpm.size * 9 / 10] - bpm[bpm.size / 10])
    }

    fun candidates(
        hr: List<HrRow>, gravity: List<GravitySample>, config: NapConfig, after: Long, offset: Long,
    ): List<NapCandidate> {
        if (!config.enabled || hr.isEmpty()) return emptyList()
        val bins = hr.filter { it.bpm in 25..220 }.groupBy { Math.floorDiv(it.ts, binSeconds) * binSeconds }
            .mapNotNull { (start, rows) ->
                // A packet burst cannot establish a five-minute plateau.
                val minutes = rows.groupBy { it.ts / 60 }.toSortedMap()
                if (minutes.size != 5 || minutes.values.any { it.size < SleepStager.rhrMinBinSamples }) return@mapNotNull null
                val summary = pulse(rows)
                Bin(start, summary, summary.spread <= config.hrSettleMarginBpm, minutes.values.map(::pulse))
            }.sortedBy { it.start }
        var first = 0
        val candidates = mutableListOf<NapCandidate>()
        for (i in bins.indices) {
            if (i > 0 && bins[i].start != bins[i - 1].start + binSeconds) first = i
            if (bins[i].steady) continue
            if (first in 1 until i && bins[i].start + binSeconds > after) {
                val candidate = boundedPlateau(bins, first, i, hr, config)
                if (candidate != null && candidate.end > after &&
                    !SleepStager.isOvernightOnset(candidate.start, offset) && !SleepStager.isOvernightOnset(candidate.end - 1, offset) &&
                    gravity.none { it.ts in candidate.start until candidate.end }) candidates.add(candidate)
            }
            first = i + 1
        }
        return candidates
    }

    private fun boundedPlateau(bins: List<Bin>, first: Int, right: Int, hr: List<HrRow>, config: NapConfig): NapCandidate? {
        val before = bins[first - 1]
        val start = bins[first].start
        val end = bins[right].start
        if (before.steady || before.start + binSeconds != start ||
            (end - start) / 60 !in config.minNapMinutes..config.maxNapMinutes) return null
        val mean = NapDetector.meanHrIn(hr, start, end - 1) ?: return null
        val margin = config.hrSettleMarginBpm
        fun elevated(bin: Bin) = !bin.steady && bin.pulse.median >= mean + margin
        // Require a transition from a higher, more variable pulse before the plateau.
        val settledAfterActivity = (maxOf(1, first - precedingBins + 1) until first).any { j ->
            bins[j - 1].start >= start - precedingBins * binSeconds &&
                bins[j].start - bins[j - 1].start == binSeconds && elevated(bins[j - 1]) && elevated(bins[j])
        }
        if (!settledAfterActivity) return null

        // Confirm the minimum duration using the measured edge minutes. Rounding a
        // partly active bin to five quiet minutes can turn a short break into a nap.
        fun settled(pulse: Pulse) = pulse.settledNear(mean, margin)
        val from = start + bins[first].minutes.takeWhile { !settled(it) }.size * 60
        val to = end - bins[right - 1].minutes.takeLastWhile { !settled(it) }.size * 60
        if (to - from < config.minNapMinutes * 60L) return null
        val onset = if (from == start) from - before.minutes.takeLastWhile(::settled).size * 60 else from
        val wake = if (to == end) to + bins[right].minutes.takeWhile(::settled).size * 60 else to
        if (wake - onset > config.maxNapMinutes * 60L) return null
        return NapCandidate(onset, wake, NapDetector.meanHrIn(hr, onset, wake - 1), 0.0, cardiacOnly = true)
    }
}
