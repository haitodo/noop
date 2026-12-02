package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import com.noop.R
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepOverviewCard(
    nightLabel: String,
    asleepMinutes: Double?,
    stages: Stages?,
    includesNaps: Boolean,
    palette: SleepStagePalette,
    score: Double?,
    source: String,
) {
    NoopCard(tint = Palette.restColor) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(
                            if (includesNaps) R.string.sleep_duration_including_naps
                            else R.string.l10n_sleep_screen_asleep_duration_3638413f,
                        ),
                        modifier = Modifier.padding(end = Metrics.space8),
                        style = NoopType.headline,
                        color = Palette.textPrimary,
                    )
                    Text(nightLabel, modifier = Modifier.align(Alignment.CenterVertically),
                        style = NoopType.subhead, color = Palette.textSecondary)
                }
                Text(
                    asleepMinutes?.let { overviewDuration(it) } ?: "—",
                    style = NoopType.display(36f),
                    color = Palette.textPrimary,
                )
            }
            if (stages != null) {
                val sleepingStages = listOf("deep" to stages.deep, "light" to stages.light, "rem" to stages.rem)
                if (stages.asleep > 0) {
                    Row(Modifier.fillMaxWidth().height(Metrics.space8).clip(RoundedCornerShape(Metrics.cornerPill))) {
                        for ((stage, minutes) in sleepingStages) {
                            if (minutes > 0) {
                                Box(Modifier.weight(minutes.toFloat()).fillMaxHeight().background(stageColorForRamp(stage, palette)))
                            }
                        }
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(Metrics.space8),
                ) {
                    for ((stage, minutes) in sleepingStages) {
                        Column(Modifier.padding(end = Metrics.space4).semantics(mergeDescendants = true) {}) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Metrics.space4),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(Metrics.space8).background(stageColorForRamp(stage, palette), CircleShape))
                                Text(localizedSleepStage(stage), style = NoopType.subhead, color = Palette.textSecondary)
                            }
                            Text(overviewDuration(minutes), style = NoopType.chartValue, color = Palette.textPrimary)
                        }
                    }
                }
            }
            if (score != null) {
                SleepHairline()
                FlowRow(
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                    verticalArrangement = Arrangement.spacedBy(Metrics.space4),
                ) {
                    Text(stringResource(R.string.ja_ext_g01_sleep_performance), style = NoopType.subhead, color = Palette.textSecondary)
                    Text(score.roundToInt().toString(), style = NoopType.metricInline, color = Palette.textPrimary)
                    Text(stringResource(sleepScoreWordRes(score)), style = NoopType.subhead, color = Palette.textSecondary)
                    SourceBadge(text = source, tint = Palette.restColor)
                }
            }
        }
    }
}

@Composable
private fun overviewDuration(minutes: Double): String {
    val total = minutes.roundToInt().coerceAtLeast(0)
    return if (total < 60) stringResource(R.string.ja_ext_g01_duration_minutes, total)
    else stringResource(R.string.ja_ext_g05_hours_minutes, total / 60, total % 60)
}
