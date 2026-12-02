package com.noop.ui

import androidx.annotation.StringRes
import com.noop.R
import com.noop.analytics.CoachSuggestions.Prompt

/** Questions shown by the Today launcher and the Coach composer. */
internal object CoachPrompts {
    val launcher = listOf(
        R.string.coach_prompt_recovery_trend,
        R.string.coach_prompt_train_or_rest,
        R.string.coach_prompt_low_hrv,
        R.string.coach_prompt_improve_sleep,
    )

    val followUp = listOf(
        R.string.coach_prompt_more,
        R.string.coach_prompt_next,
        R.string.coach_prompt_compare_week,
        R.string.coach_prompt_action_plan,
    )

    @StringRes
    fun resource(prompt: Prompt): Int = when (prompt) {
        Prompt.RECOVERY_TREND -> R.string.coach_prompt_recovery_trend
        Prompt.TODAY_TRAINING -> R.string.coach_prompt_today_training
        Prompt.ANALYSE_SLEEP -> R.string.coach_prompt_analyse_sleep
        Prompt.RUN_DOWN -> R.string.coach_prompt_run_down
        Prompt.ACTIVE_RECOVERY -> R.string.coach_prompt_active_recovery
        Prompt.QUALITY_SESSION -> R.string.coach_prompt_quality_session
        Prompt.PUSH_TODAY -> R.string.coach_prompt_push_today
        Prompt.HRV_DOWN -> R.string.coach_prompt_hrv_down
        Prompt.POOR_SLEEP -> R.string.coach_prompt_poor_sleep
        Prompt.HIGH_EFFORT -> R.string.coach_prompt_high_effort
    }
}

/**
 * A question handed over by the Today Coach launcher sheet, for [CoachScreen] to send once (#1862).
 *
 * Swift passes this on the shared `AICoachEngine`, which is an app-wide `EnvironmentObject`. Android has
 * no equivalent shared instance here: `CoachScreen` takes `viewModel()`, which is scoped to the nav
 * back-stack entry, so state set from Today would reach a different object. A process-scoped holder is
 * the smallest thing that actually crosses that boundary.
 *
 * `@Volatile` because it is written on the main thread and read by the screen's first composition.
 * Setting it performs NO network work by itself; the send still happens in the Coach screen, which owns
 * the consent and error surface.
 */
object CoachHandoff {
    @Volatile
    var pendingPrompt: String? = null

    /** Take the pending question and clear it, so a recomposition cannot send it twice. */
    fun consume(): String? {
        val p = pendingPrompt
        pendingPrompt = null
        return p
    }
}
