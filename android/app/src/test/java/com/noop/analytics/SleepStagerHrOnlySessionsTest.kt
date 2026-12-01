package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import com.noop.data.RrInterval
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whole HR-only sessions (#1801), and the physiology they report (#1884).
 *
 * The night is synthetic: a slow HR drift well under the window median, so the spine puts it in the
 * sleep band. That is enough to exercise assembly and the null contract; it is NOT a claim that the
 * staging is accurate on a real night, which no test here can establish.
 */
class SleepStagerHrOnlySessionsTest {

    /**
     * A field-shaped window: `aH` hours awake around 74 +/- 11 bpm, then `nH` hours asleep around
     * 64 +/- 5 — the shape the #1801 report shows. The same generator the anchor tests use, so the two
     * files cannot drift into disagreeing about what a detectable night looks like.
     */
    private fun window(aH: Int = 16, nH: Int = 8): Pair<List<HrSample>, List<RrInterval>> {
        val t0 = 1_788_300_000L
        val hr = ArrayList<HrSample>()
        val rr = ArrayList<RrInterval>()
        var i = 0
        while (i < aH * 3600) {
            val bpm = 74 + (Math.sin(i / 500.0) * 11).toInt()
            hr.add(HrSample("d", t0 + i, bpm)); rr.add(RrInterval("d", t0 + i, 60000 / bpm)); i++
        }
        var j = 0
        while (j < nH * 3600) {
            val bpm = 64 + (Math.sin(j / 900.0) * 5).toInt()
            val t = t0 + aH * 3600L + j
            hr.add(HrSample("d", t, bpm)); rr.add(RrInterval("d", t, 60000 / bpm)); j++
        }
        return hr to rr
    }

    @Test
    fun `a low-HR night becomes at least one staged session`() {
        val (hr, rr) = window()
        val out = SleepStager.hrOnlySessions("2026-09-23", hr, rr, emptyList())
        assertTrue("expected at least one night, got ${out.size}", out.isNotEmpty())
        assertTrue("every session must carry stages", out.all { it.stages.isNotEmpty() })
        assertTrue("every session must span at least minSleepMin",
            out.all { (it.end - it.start) >= SleepStager.minSleepMin * 60L })
        // Conservative by design: it may under-read a night, but must never invent more sleep than the
        // window holds.
        assertTrue("total must not exceed the 8 h actually asleep",
            out.sumOf { it.end - it.start } <= 8 * 3600L)
    }

    /**
     * #1884 reversed the null contract this used to pin, so the reasoning is worth keeping beside it.
     *
     * #1801 withheld restingHR and avgHRV here on the grounds that a baseline is the one thing a false
     * positive cannot be unwound from. What the field logs showed is that the withholding was the more
     * damaging error: the values are MEASURED, not inferred. The bounds are what heart rate infers —
     * which is why the session still marks itself `hrOnly` — but each RMSSD is computed over its own
     * 5-minute window, so fuzzy bounds change WHICH windows are included, not whether any one of them
     * is valid. Resting HR is HR-derived, and an HR-only night is precisely the night with plenty of HR.
     *
     * The marker travels with the session, so a consumer that wants to weigh these down still can.
     */
    @Test
    fun `an HR-only session reports measured resting HR and HRV and still marks itself`() {
        val (hr, rr) = window()
        val s = SleepStager.hrOnlySessions("2026-09-23", hr, rr, emptyList()).first()
        assertTrue("must still be flagged hrOnly", s.hrOnly)
        assertNotNull("restingHR is HR-derived and must be reported", s.restingHR)
        assertNotNull("avgHRV must be reported when R-R is present", s.avgHRV)
    }

    /**
     * The honest boundary of the change: reporting is driven by whether the INPUT exists, not by the
     * `hrOnly` flag. With no R-R there is nothing to compute an RMSSD from, so HRV is still absent —
     * and resting HR, which needs only HR, is still reported. A regression that re-blanked HRV wholesale
     * would pass the test above if it also happened to blank on missing R-R; this separates them.
     */
    @Test
    fun `an HR-only session without R-R still reports resting HR`() {
        val (hr, _) = window()
        val s = SleepStager.hrOnlySessions("2026-09-23", hr, emptyList(), emptyList()).first()
        assertTrue("must still be flagged hrOnly", s.hrOnly)
        assertNotNull("restingHR needs only HR", s.restingHR)
        assertNull("no R-R means no RMSSD to report", s.avgHRV)
    }

    /** A stretch below the minimum-duration gate is not a night. */
    @Test
    fun `a short low-HR stretch is not a night`() {
        val (hr, rr) = window(aH = 16, nH = 8)
        val cut = 1_788_300_000L + 16 * 3600L + 1500L   // ~25 min of night, well under minSleepMin
        assertTrue(
            SleepStager.hrOnlySessions("2026-09-23", hr.filter { it.ts < cut }, rr.filter { it.ts < cut }, emptyList())
                .isEmpty()
        )
    }

    @Test
    fun fallbackUsesMotionAndStoredStagesFromTheCandidateNight() = runBlocking {
        val start = 20_000L * 86400L
        val day = AnalyticsEngine.dayString(start)
        val hr = (-7200..36000 step 10).map { t ->
            HrSample("d", start + t, if (t in 0 until 28800) 60 else 85)
        }
        fun gravity(t: Int) = GravitySample("d", start + t, 0.0, 0.0, 1.0)
        suspend fun fallback(motion: List<GravitySample>, stored: List<DetectedSleep> = emptyList(),
                             useStored: Boolean = false) =
            SleepFallback.forWindow(day, hr, emptyList(), emptyList(), motion, emptyList(), useStored, {}) { stored }

        val expected = fallback(emptyList()).single()
        val earlier = listOf(gravity(-7200), gravity(-7195))
        val provided = fallback(earlier)
        assertEquals(expected, provided.single())
        assertTrue(expected.hrOnly)
        val result = AnalyticsEngine.analyzeDay(day = day, hr = hr, gravity = earlier, providedSleep = provided,
            useSleepStagerV2 = true, profile = UserProfile(weightKg = 75.0, heightCm = 178.0, age = 30.0, sex = "male"))
        assertEquals(listOf(expected), result.sleepSessions)
        assertTrue(result.daily.totalSleepMin!! in 470.0..480.0)

        assertTrue(fallback((0 until 28800 step 60).map(::gravity)).isEmpty())
        val partial = (3600..9000 step 30).map(::gravity)
        val cardiac = fallback(partial).single()
        assertTrue(SleepStager.detectSleep(hr = hr, gravity = partial).isNotEmpty())
        val mixed = AnalyticsEngine.analyzeDay(day = day, hr = hr, gravity = partial, providedSleep = listOf(cardiac),
            useSleepStagerV2 = true, profile = UserProfile(weightKg = 75.0, heightCm = 178.0, age = 30.0, sex = "male"))
        assertEquals(listOf(cardiac), mixed.sleepSessions)
        assertEquals(expected.start, cardiac.start)
        assertEquals(expected.end, cardiac.end)

        val nearlyContinuous = (-7200..36000 step 60).filterNot { it in 9000..9600 }.map(::gravity)
        assertTrue(SleepFallback.forWindow(day, hr, emptyList(), emptyList(), nearlyContinuous, emptyList(), true, {}) {
            error("A small motion gap cannot leave a cardiac candidate below the motion floor")
        }.isEmpty())
        val recorded = expected.copy(hrOnly = false)
        assertEquals(listOf(recorded), fallback(earlier, listOf(recorded), useStored = true))
        assertTrue(fallback(earlier, listOf(recorded)).isEmpty())
        val yesterday = recorded.copy(start = start - 86400, end = start - 57600)
        assertEquals(listOf(expected), fallback(earlier, listOf(yesterday)))
    }

    /** No HR at all cannot produce a night, and must not throw. */
    @Test
    fun `no hr yields nothing`() {
        assertTrue(SleepStager.hrOnlySessions("2026-09-23", emptyList(), emptyList(), emptyList()).isEmpty())
    }
}
