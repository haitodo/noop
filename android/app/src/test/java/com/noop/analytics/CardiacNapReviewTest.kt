package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrRow
import org.junit.Assert.*
import org.junit.Test

class CardiacNapReviewTest {
    private val start = 14 * 3600L
    private val config = NapConfig(enabled = true)

    private fun pulses(plateau: Int, minutes: Int, activeBefore: Boolean = true): List<HrRow> =
        (-15 * 60 until (minutes + 5) * 60 step 5).map { s ->
            val active = (s < 0 && activeBefore) || s >= minutes * 60
            HrRow(start + s, if (active) plateau + (if (s % 10 == 0) 10 else 26) else plateau)
        }

    @Test fun boundedSettlingWithoutMotionIsAReviewProposal() {
        for (bpm in listOf(60, 80)) {
            val c = CardiacNapReview.candidates(pulses(bpm, 35), emptyList(), config, 0, 0).single()
            assertTrue(c.cardiacOnly)
            assertEquals(start, c.start)
            assertEquals(start + 35 * 60, c.end)
            assertEquals(bpm, c.meanHr)
        }
    }

    @Test fun sittingMissingDataAndUnfinishedOrPreviouslyReviewedWindowsAreNotProposed() {
        val hr = pulses(75, 35)
        val motion = listOf(GravitySample("", start + 600, 0.0, 0.0, 1.0))
        assertTrue(CardiacNapReview.candidates(hr, motion, config, 0, 0).isEmpty())
        assertTrue(CardiacNapReview.candidates(pulses(75, 35, false), emptyList(), config, 0, 0).isEmpty())
        assertTrue(CardiacNapReview.candidates(hr.dropLast(60), emptyList(), config, 0, 0).isEmpty())
        assertTrue(CardiacNapReview.candidates(hr.filterNot { it.ts in start+600 until start+1200 }, emptyList(), config, 0, 0).isEmpty())
        assertTrue(CardiacNapReview.candidates(hr, emptyList(), config, start + 35 * 60, 0).isEmpty())
        assertTrue(CardiacNapReview.candidates(hr, emptyList(), NapConfig(enabled = false), 0, 0).isEmpty())
    }

    @Test fun anActiveEdgeMinuteCannotRoundAShortBreakUpToTwentyMinutes() {
        val hr = pulses(70, 20).map { sample ->
            if (sample.ts in start + 19 * 60 until start + 20 * 60 && sample.ts % 15 == 0L)
                sample.copy(bpm = 90) else sample
        }
        assertTrue(CardiacNapReview.candidates(hr, emptyList(), config, 0, 0).isEmpty())
    }
}
