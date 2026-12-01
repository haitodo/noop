package com.noop.ui

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CoachBriefSettingsTest {
    @Test fun consumesOnlyTodaysBriefAndPreservesItsSharingScope() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences(javaClass.name, Context.MODE_PRIVATE)
        val settings = CoachBriefSettings(prefs)
        val today = LocalDate.of(2026, 12, 2)
        settings.storeGeneratedBrief(today.minusDays(1), CoachBrief("Yesterday's brief", "old-scope"))

        assertNull(settings.consumeStoredBrief(today))

        val brief = CoachBrief("Today's brief", "current-scope")
        settings.storeGeneratedBrief(today, brief)
        assertEquals(brief, settings.consumeStoredBrief(today))
        assertNull(settings.consumeStoredBrief(today))
    }
}
