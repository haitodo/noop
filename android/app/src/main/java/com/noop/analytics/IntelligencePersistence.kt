package com.noop.analytics

import com.noop.data.DailyMetric
import com.noop.data.GravitySample
import com.noop.data.HrSample
import com.noop.data.MetricSeriesRow
import com.noop.data.ScoreInputProvenanceRow
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository

/** Persistence-only helpers kept out of the already large scoring orchestrator. */
internal object IntelligencePersistence {
    fun historyRepairIsPending(effortDone: Boolean, sleepWearDone: Boolean): Boolean =
        !effortDone || !sleepWearDone

    data class LegacyScoreSnapshot(
        val avgHrv: Double,
        val recovery: Double?,
        val respRateBpm: Double?,
        val avgSdnn: Double?,
        val recoverySource: String?,
    )

    data class LegacyScoreClock(
        val nowLocalMidnight: Long,
        val nowSeconds: Long,
        val tzOffsetSeconds: Long,
    )

    data class ComputedWindow(
        val deviceId: String,
        val from: String,
        val to: String,
        val dailies: List<DailyMetric>,
        val metricRows: List<MetricSeriesRow>,
        val provenance: List<ScoreInputProvenanceRow>,
        val markerSourceIds: List<String>,
    )

    /** Keep the per-day repair loop outside the instrumented scoring coroutine's bytecode budget. */
    suspend fun persistComputedWindow(repo: WhoopRepository, window: ComputedWindow, preserveUnscoredHistory: Boolean) {
        val windows = if (preserveUnscoredHistory) byScoredDay(window) else listOf(window)
        for (part in windows) part.persistInto(repo)
    }

    private suspend fun ComputedWindow.persistInto(repo: WhoopRepository) =
        repo.replaceComputedScoreWindow(this)

    /** Per-day repair writes leave older, unscorable cached days and their provenance intact. */
    fun byScoredDay(window: ComputedWindow): List<ComputedWindow> {
        val dailiesByDay = window.dailies.groupBy { it.day }
        val metricsByDay = window.metricRows.groupBy { it.day }
        val provenanceByDay = window.provenance.groupBy { it.day }
        return dailiesByDay.keys.sorted().map { day ->
            window.copy(from = day, to = day,
                dailies = dailiesByDay.getValue(day),
                metricRows = metricsByDay[day].orEmpty(),
                provenance = provenanceByDay[day].orEmpty())
        }
    }

    suspend fun prepareComputedWindow(
        repo: WhoopRepository,
        importedDeviceId: String,
        computedId: String,
        from: String,
        to: String,
        dailies: List<DailyMetric>,
        metricRows: List<MetricSeriesRow>,
        cycle: PhysiologicalStepCycleEngine.Result,
        candidatePriorities: List<Pair<String, Int>>,
        ownerByDay: Map<String, String>,
        legacyClock: LegacyScoreClock,
        computed: MutableList<IntelligenceEngine.Computed>,
    ): ComputedWindow {
        val mutableDailies = dailies.toMutableList()
        val snapshots = preserveLegacyScores(
            repo, computedId, from, to, mutableDailies, ownerByDay,
            legacyClock,
        )
        applyLegacyScoresToOutput(computed, snapshots)
        val provenance = scoreProvenance(computedId, mutableDailies, metricRows, ownerByDay, snapshots)
        return ComputedWindow(
            deviceId = computedId,
            from = from,
            to = to,
            dailies = mutableDailies,
            metricRows = (metricRows + cycle.recoveredOwnerMarkerRows)
                .distinctBy { Triple(it.deviceId, it.day, it.key) },
            provenance = provenance,
            markerSourceIds = DayCycleIntelligenceIntegration.markerRewriteSourceIds(
                repo.computedSourceIds(importedDeviceId),
                candidatePriorities.map { (owner, _) -> repo.computedDeviceId(owner) },
            ),
        )
    }

    fun scoreProvenance(
        computedId: String,
        dailies: List<DailyMetric>,
        metricRows: List<MetricSeriesRow>,
        ownerByDay: Map<String, String>,
        legacySnapshots: Map<String, LegacyScoreSnapshot> = emptyMap(),
    ): List<ScoreInputProvenanceRow> {
        val byCell = LinkedHashMap<Pair<String, String>, ScoreInputProvenanceRow>()
        for (daily in dailies) {
            val source = ownerByDay[daily.day] ?: continue
            if (daily.recovery != null) {
                val legacy = legacySnapshots[daily.day]
                val recoverySource = legacy?.recoverySource ?: if (legacy == null) source else null
                if (recoverySource != null) {
                    byCell[daily.day to "recovery"] = ScoreInputProvenanceRow(
                        computedId, daily.day, "recovery", recoverySource,
                    )
                }
            }
            if (daily.strain != null) {
                byCell[daily.day to "strain"] = ScoreInputProvenanceRow(
                    computedId, daily.day, "strain", source,
                )
            }
        }
        for (point in metricRows) {
            val source = ownerByDay[point.day] ?: continue
            byCell[point.day to point.key] = ScoreInputProvenanceRow(
                computedId, point.day, point.key, source,
            )
        }
        return byCell.values.toList()
    }

    private suspend fun preserveLegacyScores(
        repo: WhoopRepository,
        computedId: String,
        from: String,
        to: String,
        dailies: MutableList<DailyMetric>,
        ownerByDay: Map<String, String>,
        clock: LegacyScoreClock,
    ): Map<String, LegacyScoreSnapshot> {
        val existingByDay = repo.dailyMetrics(computedId, from, to).associateBy { it.day }
        val snapshots = LinkedHashMap<String, LegacyScoreSnapshot>()
        for (index in dailies.indices) {
            val fresh = dailies[index]
            val existing = existingByDay[fresh.day] ?: continue
            val oldHrv = existing.avgHrv ?: continue
            if (fresh.avgHrv != null || (fresh.totalSleepMin ?: 0.0) <= 0.0) continue
            val owner = ownerByDay[fresh.day] ?: continue
            val dayStart = try {
                java.time.LocalDate.parse(fresh.day).toEpochDay() * 86_400L - clock.tzOffsetSeconds
            } catch (_: java.time.format.DateTimeParseException) { continue }
            val readFrom = dayStart - StreamReadCap.LOOKBACK_SECONDS
            val readTo = IntelligenceEngine.sleepReadWindowEnd(
                dayStart, clock.nowLocalMidnight, clock.nowSeconds,
            )
            if (!repo.legacyWhoop5RrWithheld(owner, readFrom, readTo)) continue
            val snapshot = LegacyScoreSnapshot(
                avgHrv = oldHrv,
                recovery = existing.recovery,
                respRateBpm = existing.respRateBpm,
                avgSdnn = existing.avgSdnn,
                recoverySource = repo.scoreInputSource(computedId, fresh.day, "recovery"),
            )
            dailies[index] = fresh.copy(
                avgHrv = snapshot.avgHrv,
                recovery = snapshot.recovery,
                respRateBpm = snapshot.respRateBpm,
                avgSdnn = snapshot.avgSdnn,
            )
            snapshots[fresh.day] = snapshot
        }
        return snapshots
    }

    private fun applyLegacyScoresToOutput(
        computed: MutableList<IntelligenceEngine.Computed>,
        snapshots: Map<String, LegacyScoreSnapshot>,
    ) {
        for (index in computed.indices) {
            val snapshot = snapshots[computed[index].day] ?: continue
            computed[index] = computed[index].copy(hrv = snapshot.avgHrv, recovery = snapshot.recovery)
        }
    }

    /**
     * Earlier daily scans stop at midnight. A long sparse-motion candidate ending at that day can
     * include the start of a later recovered session. Keep the corroborated cross-midnight session
     * in the bank so the overlap sweep does not prefer the longer, truncated candidate.
     */
    fun preferRecoveredCrossDaySleep(
        kept: List<SleepSession>,
        scoredNights: List<DayResult>,
        offsetSeconds: Long,
    ): List<SleepSession> {
        val recovered = scoredNights.asSequence().filter { it.gravitySparse }
            .flatMap { it.sleepSessions.asSequence() }.filter { it.hrOnly }
            .map { it.start to it.end }.toHashSet()
        if (recovered.isEmpty()) return kept
        val restored = kept.filter { (it.startTs to it.endTs) in recovered }
        return kept.filterNot { early ->
            restored.any { later ->
                early.effectiveStartTs < later.effectiveStartTs && later.effectiveStartTs < early.endTs &&
                    early.endTs < later.endTs &&
                    SleepSessionDedup.isDuplicate(early, later) &&
                    AnalyticsEngine.dayString(early.endTs, offsetSeconds) != AnalyticsEngine.dayString(later.endTs, offsetSeconds)
            }
        }
    }

    /** Track earlier automatic sessions while rescoring completed days from the same raw streams. */
    class MotionRescore(rows: List<SleepSession>, finishedBefore: Long, offset: Long) {
        private val byDay = rows.filter {
            !it.userEdited && it.stagingSparse == true && it.motionJSON != null && it.endTs < finishedBefore
        }.groupBy { AnalyticsEngine.dayString(it.endTs, offset) }
        val superseded = ArrayList<SleepSession>()

        fun consider(result: DayResult, hr: List<HrSample>, gravity: List<GravitySample>, wristOff: List<Pair<Long, Long>>) {
            if (!result.gravitySparse) return
            for (row in byDay[result.daily.day].orEmpty()) {
                if (result.sleepSessions.none { it.start == row.startTs } && canRescoreMotionSession(row, hr, gravity, wristOff)) {
                    superseded.add(row)
                }
            }
        }
    }

    /** Verify the raw observations behind an older automatic motion session before retiring it. */
    fun canRescoreMotionSession(
        row: SleepSession, hr: List<HrSample>, gravity: List<GravitySample>, wristOff: List<Pair<Long, Long>>,
    ): Boolean {
        if (row.userEdited || row.stagingSparse != true || row.motionJSON == null ||
            row.endTs - row.startTs !in 1..SleepStager.maxMainSleepSpanS) return false
        if (gravity.binarySearchBy(row.startTs) { it.ts } < 0 || gravity.binarySearchBy(row.endTs) { it.ts } < 0) return false
        val motion = SleepStager.sessionEpochMotion(row.startTs, row.endTs, gravity)
        if (motion.none { it > 0 } || WhoopRepository.encodeDoubleArray(motion) != row.motionJSON) return false

        // A pruned HR stream must not erase banked history. Require a pulse in every
        // minute of the old session, allowing only gaps explicitly explained by wrist-off.
        val first = row.startTs / 60
        val last = (row.endTs - 1) / 60
        val observed = BooleanArray((last - first + 1).toInt())
        for (sample in hr) {
            if (sample.ts >= row.endTs) break
            if (sample.ts >= row.startTs) observed[(sample.ts / 60 - first).toInt()] = true
        }
        return observed.indices.all { i ->
            val start = (first + i) * 60
            observed[i] || wristOff.any { (a, b) -> a <= maxOf(start, row.startTs) && b >= minOf(start + 60, row.endTs) }
        }
    }

    suspend fun persistDetectedSleepDetails(
        repo: WhoopRepository,
        computedId: String,
        kept: List<SleepSession>,
        scoredNights: List<DayResult>,
        superseded: List<SleepSession>,
    ) {
        // Only kept (not edited/dismissed) sessions receive their per-epoch motion and band-state arrays.
        // Missing streams remain absent rather than being materialised as synthetic zero arrays.
        repo.upsertSleepSessions(kept, scoredNights.flatMap { it.restagedStarts }.toSet(), superseded)
        val keptStarts = kept.map { it.startTs }.toHashSet()
        val motionByStart = HashMap<Long, List<Double>>()
        val sleepStateByStart = HashMap<Long, List<Int>>()
        for (result in scoredNights) {
            for ((start, motion) in result.sessionMotionByStart) {
                if (start in keptStarts) motionByStart[start] = motion
            }
            for ((start, states) in result.sessionSleepStateByStart) {
                if (start in keptStarts) sleepStateByStart[start] = states
            }
        }
        for ((start, motion) in motionByStart) repo.persistSessionMotion(computedId, start, motion)
        for ((start, states) in sleepStateByStart) repo.persistSessionSleepState(computedId, start, states)
    }
}

/** Keep the oversized scoring orchestrator at a single, auditable transactional call site. */
internal suspend fun WhoopRepository.replaceComputedScoreWindow(
    window: IntelligencePersistence.ComputedWindow,
) = replaceComputedScoreWindow(
    deviceId = window.deviceId,
    from = window.from,
    to = window.to,
    dailyMetrics = window.dailies,
    metricPoints = window.metricRows,
    provenance = window.provenance,
    replaceMetricKeys = listOf(DayCycleIntelligenceIntegration.ONSET_KEY),
    replaceMetricSourceIds = window.markerSourceIds,
)
