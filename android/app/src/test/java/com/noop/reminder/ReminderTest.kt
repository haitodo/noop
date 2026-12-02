package com.noop.reminder

import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderTest {
    @Test fun reconnectPreservesTheOfflineSlotAndOnlyAWritableMatchingStrapYieldsToWake() {
        assertEquals(StrapSlotAction.ApplyWakeSettings, strapSlotAction(null, "a", "a", null))
        assertEquals(StrapSlotAction.PreserveReminder, strapSlotAction("a", null, null, 42))
        assertEquals(StrapSlotAction.PreserveReminder, strapSlotAction("a", "a", "a", null))
        assertEquals(StrapSlotAction.PreserveReminder, strapSlotAction("a", "a", null, 42))
        assertEquals(StrapSlotAction.ApplyWakeSettings, strapSlotAction("a", "b", "b", 42))
        assertEquals(StrapSlotAction.ReplaceReminderWithWake, strapSlotAction("a", "a", "a", 42))
    }

    private val zone = ZoneId.of("America/New_York")
    private fun at(value: String) = ZonedDateTime.parse(value).toInstant().toEpochMilli()

    @Test fun dailyUsesLocalTimeAcrossDaylightSavingChanges() {
        val time = LocalTime.of(9, 15)
        for ((before, after) in listOf(
            "2026-03-07T09:15-05:00" to "2026-03-08T09:15-04:00",
            "2026-10-31T09:15-04:00" to "2026-11-01T09:15-05:00",
        )) assertEquals(at(after), nextDaily(time, at(before), zone))
        assertEquals(at("2026-11-01T09:15-05:00"), nextDaily(time, at("2026-11-01T09:14-05:00"), zone))
    }

    @Test fun dailyDoesNotRepeatDuringTheSecondOccurrenceOfAnOverlappingHour() {
        assertEquals(at("2026-11-02T01:30-05:00"),
            nextDaily(LocalTime.of(1, 30), at("2026-11-01T01:30-04:00"), zone))
    }

    @Test fun countdownKeepsRemainingDurationAcrossClockChangesAndUsesSavedInstantAfterBoot() {
        val hour = Duration.ofHours(1).toMillis()
        val timer = Reminder("timer", "Break", hour, elapsedDeadline = hour, bootCount = 8)
        val changed = ReminderClock(wall = 3 * hour, elapsed = hour / 2, bootCount = 8)
        assertEquals(hour / 2, timer.dueAt(changed) - changed.wall)
        assertEquals(hour, timer.dueAt(changed.copy(bootCount = 9)))
    }
}
