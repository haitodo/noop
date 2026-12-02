package com.noop.ai

import android.content.Context
import androidx.annotation.StringRes
import com.noop.R
import com.noop.analytics.RankedEffect
import com.noop.analytics.ScoreConfidence
import java.util.Locale
import kotlin.math.roundToInt

/** Request prose follows the app locale, while questions and imported labels remain user data. */
internal class CoachRequestText(
    private val locale: Locale,
    private val getString: (Int, Array<out Any>) -> String,
) {
    constructor(context: Context) : this(context.resources.configuration.locales[0], { id, args ->
        if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
    })

    operator fun invoke(@StringRes id: Int, vararg args: Any): String = getString(id, args)

    fun systemPrompt(custom: String): String {
        val instructions = custom.trim().ifEmpty { this(R.string.coach_request_default_instructions) }
        return if (locale.language == Locale.JAPANESE.language) {
            this(R.string.coach_request_japanese_system_format, this(R.string.coach_request_japanese_reply), instructions)
        } else {
            instructions
        }
    }

    fun pattern(effect: RankedEffect): String {
        if (locale.language != Locale.JAPANESE.language) {
            return "${effect.behavior}: ${effect.sentence()} [${effect.confidence.raw}]"
        }
        val lag = when (effect.lag) {
            0 -> this(R.string.coach_request_pattern_same_day)
            1 -> this(R.string.l10n_insights_screen_next_morning_61d1ea83)
            else -> this(R.string.coach_request_pattern_lag, effect.lag)
        }
        val confidence = when (effect.confidence) {
            ScoreConfidence.CALIBRATING -> R.string.coach_request_pattern_confidence_low
            ScoreConfidence.BUILDING -> R.string.coach_request_pattern_confidence_medium
            ScoreConfidence.SOLID -> R.string.coach_request_pattern_confidence_high
        }
        val e = effect.effect
        return this(R.string.coach_request_pattern_summary, effect.behavior, lag,
            e.meanWith.roundToInt(), e.nWith, e.meanWithout.roundToInt(), e.nWithout, this(confidence))
    }
}
