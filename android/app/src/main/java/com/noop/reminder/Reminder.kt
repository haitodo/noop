package com.noop.reminder

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

internal data class Reminder(
    val id: String,
    val title: String,
    val atMillis: Long,
    val dailyTime: LocalTime? = null,
    val elapsedDeadline: Long? = null,
    val bootCount: Int? = null,
    val strapAddress: String? = null,
    val strapRequestedAt: Long = 0,
) {
    // A countdown follows elapsed time across clock changes. Its saved wall time is
    // the fallback across a reboot, when the elapsed clock starts again from zero.
    fun dueAt(now: ReminderClock): Long =
        if (elapsedDeadline != null && bootCount == now.bootCount)
            now.wall + (elapsedDeadline - now.elapsed)
        else atMillis
}

internal data class ReminderClock(val wall: Long, val elapsed: Long, val bootCount: Int)

internal enum class StrapSlotAction { ApplyWakeSettings, PreserveReminder, ReplaceReminderWithWake }

internal fun strapSlotAction(
    reservedAddress: String?, connectedAddress: String?, writableAddress: String?, wakeEpoch: Long?,
): StrapSlotAction = when {
    reservedAddress == null -> StrapSlotAction.ApplyWakeSettings
    connectedAddress == null -> StrapSlotAction.PreserveReminder
    connectedAddress != reservedAddress -> StrapSlotAction.ApplyWakeSettings
    wakeEpoch == null || writableAddress != reservedAddress -> StrapSlotAction.PreserveReminder
    else -> StrapSlotAction.ReplaceReminderWithWake
}

internal fun nextDaily(time: LocalTime, after: Long, zone: ZoneId): Long {
    val today = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
    val occurrence = today.atTime(time).atZone(zone).toInstant().toEpochMilli()
    return if (occurrence > after) occurrence
    else today.plusDays(1).atTime(time).atZone(zone).toInstant().toEpochMilli()
}
