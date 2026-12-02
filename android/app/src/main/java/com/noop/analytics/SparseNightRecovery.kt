package com.noop.analytics

import com.noop.analytics.SleepStager.Period
import com.noop.data.GravitySample
import com.noop.data.HrSample

/** Recover intermittent motion around a confirmed overnight run when the sleeping pulse is elevated. */
internal object SparseNightRecovery {
    /** Within an ordinary HR-vouched dropout, only stage time the cardiac evidence supports. */
    fun unsupportedInGaps(p: Period, gravity: List<GravitySample>, hr: List<HrSample>, baseline: Double): List<Pair<Long, Long>> {
        val unsupported = mutableListOf<Pair<Long, Long>>()
        for (i in 1 until gravity.size) {
            val a = gravity[i - 1].ts
            val b = gravity[i].ts
            if (b > p.end) break
            if (a < p.start || b - a <= SleepStager.maxGapMin * 60L) continue
            val samples = pulseWindow(hr, a, b)
            val band = baseline * SleepStager.hrSleepBandMult
            if (samples.isEmpty() || samples.count { it.bpm <= band } * 2 < samples.size) continue
            var onset: Long? = null
            var prev = Long.MIN_VALUE
            fun close() {
                val first = onset ?: return
                if (prev - first + 1 >= SleepStager.mergeMin) {
                    unsupported.add(maxOf(a, first * 60) to minOf(b, (prev + 1) * 60))
                }
                onset = null
            }
            for ((minute, rows) in samples.groupBy { it.ts / 60 }) {
                val elevated = rows.size >= SleepStager.rhrMinBinSamples && rows.count { it.bpm > band } * 2 > rows.size
                if (minute != prev + 1 || !elevated) close()
                if (elevated && onset == null) onset = minute
                prev = minute
            }
            close()
        }
        return unsupported
    }

    private fun pulseWindow(hr: List<HrSample>, start: Long, end: Long): List<HrSample> {
        fun at(ts: Long) = hr.binarySearchBy(ts) { it.ts }.let { if (it < 0) -it - 1 else it }
        return hr.subList(at(start), at(end))
    }

    fun extend(
        runs: List<Period>, raw: List<Period>, motion: List<Period>, gravity: List<GravitySample>, hr: List<HrSample>,
        wristOff: List<Pair<Long, Long>>, baseline: Double, offset: Long,
    ): Map<Period, Period> {
        val minSleep = SleepStager.minSleepMin * 60L
        val seeds = runs.filter { it.stage == "sleep" && it.end - it.start > minSleep }
        val replacements = mutableMapOf<Period, Period>()
        val chain = mutableListOf<Period>()

        fun finishChain() {
            if (chain.size < 3) return
            // Keep strictly quiet edges. The looser motion threshold only connects
            // observations in the interior, where a brief turn can split a sleep run.
            val edges = raw.filter { it.stage == "sleep" && it.end - it.start >= SleepStager.fragmentMergeMin * 60 &&
                it.start >= chain.first().start && it.end <= chain.last().end }
            if (edges.size < 2) return
            val start = edges.first().start
            val end = edges.last().end
            if (end - start > SleepStager.maxMainSleepSpanS ||
                !SleepStager.isOvernightOnset(start, offset) || !SleepStager.isOvernightOnset(end, offset) ||
                wristOff.any { (a, b) -> a < end && b > start }) return
            val seed = seeds.singleOrNull { it.start < end && it.end > start } ?: return
            if (seed.hrBounded || seed.start < start || seed.end > end) return
            val proposed = Period("sleep", start, end)
            if (SleepStager.isDaytimeCenter(seed, offset) || SleepStager.isDaytimeCenter(proposed, offset)) return
            val extra = pulseWindow(hr, start, seed.start) + pulseWindow(hr, seed.end + 1, end + 1)
            if (extra.isEmpty()) return
            // Ordinary low-pulse gaps already have a bridge. Restore only a chain for
            // which the raised pulse explains the failure and measured posture supports it.
            val median = HrvAnalyzer.median(extra.map { it.bpm.toDouble() })
            if (median <= baseline * SleepStager.hrSleepBandMult ||
                median > baseline * SleepStager.quiescentHRSleepMult ||
                !SleepStager.runIsDeeplyQuiescent(seed, gravity)) return
            replacements[seed] = proposed
        }

        fun canBridge(a: Long, b: Long): Boolean {
            val gap = b - a
            val maxGap = SleepStager.maxGapMin * 60L
            if (gap !in (maxGap + 1)..(2 * maxGap)) return false
            var prev = a
            var total = 0
            var inBand = 0
            for (sample in pulseWindow(hr, a, b)) {
                if (sample.ts - prev > SleepStager.hrOnlyEpochS) return false
                if (sample.bpm <= baseline * SleepStager.quiescentHRSleepMult) inBand++
                total++
                prev = sample.ts
            }
            return total > 0 && b - prev <= SleepStager.hrOnlyEpochS && inBand * 2 > total
        }

        for (block in motion) {
            val quiet = block.stage == "sleep" && block.end - block.start >= SleepStager.fragmentMergeMin * 60
            if (!quiet || chain.isNotEmpty() && !canBridge(chain.last().end, block.start)) {
                finishChain()
                chain.clear()
            }
            if (quiet) chain.add(block)
        }
        finishChain()
        return replacements
    }
}
