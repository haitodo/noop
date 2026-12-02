package com.noop.reminder

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderSchedulerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    @Test fun editDeleteAndRestoreKeepOnlyTheEarliestAlarmArmed() {
        val now = ReminderScheduler.clock(context)
        fun timer(id: String, delay: Long) = Reminder(id, id, now.wall + delay,
            elapsedDeadline = now.elapsed + delay, bootCount = now.bootCount)
        val later = timer("late", 120_000)
        val sooner = timer("soon", 60_000)
        ReminderScheduler.save(context, later)
        ReminderScheduler.save(context, sooner)
        assertEquals(now.elapsed + 60_000, alarms.single().triggerAtTime)
        ReminderScheduler.save(context, timer(sooner.id, 180_000))
        assertEquals(now.elapsed + 120_000, alarms.single().triggerAtTime)
        ReminderScheduler.remove(context, later.id)
        val manager = context.getSystemService(AlarmManager::class.java)
        manager.cancel(alarms.single().operation)
        ReminderScheduler.restore(context)
        assertEquals(now.elapsed + 180_000, alarms.single().triggerAtTime)
        ReminderScheduler.remove(context, sooner.id)
        assertTrue(alarms.isEmpty())
    }

    @Test fun simultaneousRemindersRequestOneBuzzAndAdvanceOnlyDailyReminders() {
        val now = ReminderScheduler.clock(context)
        val daily = Reminder("daily", "Stretch", now.wall - 60_000, dailyTime = LocalTime.NOON)
        val once = Reminder("once", "Call", now.wall - 60_000)
        ReminderScheduler.save(context, daily)
        ReminderScheduler.save(context, once)
        var buzzes = 0
        val record = { _: Context ->
            buzzes++
            true
        }
        ReminderScheduler.deliver(context, requestBuzz = record)
        val remaining = ReminderScheduler.list(context).single()
        assertEquals(daily.id, remaining.id)
        assertTrue(remaining.atMillis > now.wall)
        assertEquals(1, alarms.size)
        ReminderScheduler.deliver(context, requestBuzz = record)
        assertEquals(listOf(remaining), ReminderScheduler.list(context))
        assertEquals(1, buzzes)
        assertEquals(2, ReminderScheduler.lastDelivery(context)?.count)
        assertEquals(true, ReminderScheduler.lastDelivery(context)?.requested)
    }

    @Test fun unavailableStrapRecordsMissWithoutRetrying() {
        ReminderScheduler.save(context, Reminder("one", "Stretch", ReminderScheduler.clock(context).wall - 1))
        ReminderScheduler.deliver(context)
        assertEquals(false, ReminderScheduler.lastDelivery(context)?.requested)
        assertEquals("Stretch", ReminderScheduler.lastDelivery(context)?.title)
        assertTrue(ReminderScheduler.list(context).isEmpty())
        assertTrue(alarms.isEmpty())
    }

    @Test fun onlyNextOccurrenceCanOwnTheSlotAndItsTimeIsFrozenUntilReleased() {
        val now = ReminderScheduler.clock(context)
        val first = Reminder("a", "Walk", now.wall + 60_000, elapsedDeadline = now.elapsed + 60_000, bootCount = now.bootCount)
        val later = Reminder("b", "Read", now.wall + 120_000)
        ReminderScheduler.save(context, later)
        ReminderScheduler.save(context, first)
        assertFalse(ReminderScheduler.reserve(context, later, "strap-a"))
        assertTrue(ReminderScheduler.reserve(context, first, "strap-a"))
        val reserved = requireNotNull(ReminderScheduler.strapReservation(context))
        assertEquals("strap-a", reserved.strapAddress)
        assertEquals(null, reserved.elapsedDeadline)
        ReminderScheduler.restore(context, clockChanged = true)
        ReminderScheduler.save(context, first.copy(title = "Changed"))
        ReminderScheduler.remove(context, first.id)
        assertEquals(reserved, ReminderScheduler.strapReservation(context))
        assertFalse(ReminderScheduler.reserve(context, reserved, "strap-b"))
        ReminderScheduler.release(context, reserved.copy(strapAddress = "strap-b"))
        assertEquals(reserved, ReminderScheduler.strapReservation(context))
        ReminderScheduler.release(context, reserved)
        ReminderScheduler.remove(context, first.id)
        assertEquals(listOf(later), ReminderScheduler.list(context))
    }

    @Test fun offlineDailyOccurrenceDoesNotDoubleBuzzOrCopyTheNextDayToTheStrap() {
        val now = ReminderScheduler.clock(context)
        val daily = Reminder("daily", "Stretch", now.wall + 60_000, dailyTime = LocalTime.NOON)
        ReminderScheduler.save(context, daily)
        assertTrue(ReminderScheduler.reserve(context, daily, "strap-a"))
        ReminderScheduler.restore(context, clockChanged = true)
        ReminderScheduler.deliver(context, now.copy(wall = now.wall + 120_000, elapsed = now.elapsed + 120_000)) {
            error("The strap owns this occurrence")
        }
        assertEquals(true, ReminderScheduler.lastDelivery(context)?.onStrap)
        val tomorrow = ReminderScheduler.list(context).single()
        assertEquals(null, tomorrow.strapAddress)
        assertTrue(tomorrow.atMillis > ReminderScheduler.clock(context).wall)
    }
}
