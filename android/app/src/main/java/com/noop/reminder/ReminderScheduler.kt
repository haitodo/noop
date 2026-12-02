package com.noop.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import com.noop.NoopApplication
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONObject

internal object ReminderScheduler {
    const val FIRE = "com.noop.reminder.DUE"
    private const val LAST_DELIVERY = "last_delivery"

    fun preferences(context: Context) = context.getSharedPreferences("personal_reminders", Context.MODE_PRIVATE)

    fun clock(context: Context) = ReminderClock(
        System.currentTimeMillis(), SystemClock.elapsedRealtime(),
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1),
    )

    fun list(context: Context): List<Reminder> = preferences(context).all.filterKeys { it != LAST_DELIVERY }.map { (id, value) ->
        val row = JSONObject(value as String)
        Reminder(id, row.getString("title"), row.getLong("at"),
            row.optString("daily").takeIf { it.isNotEmpty() }?.let { LocalTime.parse(it) },
            if (row.has("elapsed")) row.getLong("elapsed") else null,
            if (row.has("boot")) row.getInt("boot") else null,
            row.optString("strap").takeIf { it.isNotEmpty() }, row.optLong("requestedAt"))
    }.sortedWith(compareBy(Reminder::atMillis, Reminder::id))

    private fun encode(reminder: Reminder) = JSONObject()
        .put("title", reminder.title).put("at", reminder.atMillis)
        .put("daily", reminder.dailyTime?.toString())
        .put("elapsed", reminder.elapsedDeadline).put("boot", reminder.bootCount)
        .put("strap", reminder.strapAddress)
        .put("requestedAt", reminder.strapRequestedAt.takeIf { reminder.strapAddress != null }).toString()

    fun save(context: Context, reminder: Reminder) {
        if (list(context).any { it.id == reminder.id && it.strapAddress != null }) return
        preferences(context).edit().putString(reminder.id, encode(reminder)).apply()
        schedule(context, list(context))
    }

    fun remove(context: Context, id: String) {
        if (list(context).any { it.id == id && it.strapAddress != null }) return
        preferences(context).edit().remove(id).apply()
        schedule(context, list(context))
    }

    fun strapReservation(context: Context): Reminder? = list(context).firstOrNull { it.strapAddress != null }

    // Persist ownership before the explicit write. The firmware takes one absolute
    // timestamp, even for a countdown or the next occurrence of a daily reminder.
    fun reserve(context: Context, expected: Reminder, address: String): Boolean {
        val rows = list(context)
        if (rows.firstOrNull() != expected || rows.any { it.strapAddress != null }) return false
        val now = clock(context)
        val epoch = expected.dueAt(now) / 1000
        if (epoch <= now.wall / 1000 || epoch > 0xffff_ffffL) return false
        val reserved = expected.copy(atMillis = epoch * 1000, elapsedDeadline = null, bootCount = null,
            strapAddress = address, strapRequestedAt = now.wall)
        if (!preferences(context).edit().putString(expected.id, encode(reserved)).commit()) return false
        schedule(context, list(context))
        return true
    }

    fun release(context: Context, reserved: Reminder) {
        if (strapReservation(context) != reserved) return
        preferences(context).edit().putString(reserved.id, encode(reserved.copy(strapAddress = null))).apply()
        schedule(context, list(context))
    }

    private fun schedule(context: Context, rows: List<Reminder>) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, ReminderReceiver::class.java).setAction(FIRE)
        val now = clock(context)
        val next = rows.minOfOrNull { it.dueAt(now) }
        if (next == null) {
            PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                ?.let { manager.cancel(it) }
            return
        }
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val trigger = now.elapsed + (next - now.wall).coerceAtLeast(0L)
        if (rows.all { it.strapAddress != null && it.dailyTime == null }) {
            // Only bookkeeping is due. The strap has its own clock.
            manager.set(AlarmManager.ELAPSED_REALTIME, trigger, pending)
        } else manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending)
    }

    fun restore(context: Context, clockChanged: Boolean = false) {
        val rows = list(context)
        if (rows.isEmpty()) return
        val now = clock(context)
        val edit = preferences(context).edit()
        val restored = rows.map { row ->
            val updated = when {
                row.strapAddress != null -> row
                clockChanged && row.dailyTime != null ->
                    row.copy(atMillis = nextDaily(row.dailyTime, now.wall, ZoneId.systemDefault()))
                row.elapsedDeadline != null && row.bootCount != now.bootCount ->
                    row.copy(elapsedDeadline = now.elapsed + (row.atMillis - now.wall), bootCount = now.bootCount)
                clockChanged && row.elapsedDeadline != null -> row.copy(atMillis = row.dueAt(now))
                else -> row
            }
            if (updated != row) edit.putString(row.id, encode(updated))
            updated
        }
        edit.apply()
        schedule(context, restored)
    }

    data class Delivery(val title: String, val count: Int, val at: Long, val requested: Boolean, val onStrap: Boolean)

    fun lastDelivery(context: Context): Delivery? {
        val json = preferences(context).getString(LAST_DELIVERY, null) ?: return null
        val row = JSONObject(json)
        return Delivery(row.getString("title"), row.getInt("count"), row.getLong("at"),
            row.getBoolean("requested"), row.optBoolean("onStrap"))
    }

    fun deliver(context: Context, now: ReminderClock = clock(context), requestBuzz: (Context) -> Boolean = ::requestWristBuzz) {
        val due = list(context).filter { it.dueAt(now) <= now.wall }
        val edit = preferences(context).edit()
        if (due.isNotEmpty()) {
            val offline = due.firstOrNull { it.strapAddress != null }
            val connectedReminders = due.filter {
                it.strapAddress == null && it.dueAt(now) / 1000 != offline?.atMillis?.div(1000)
            }
            val onStrap = connectedReminders.isEmpty()
            val reported = connectedReminders.ifEmpty { due }
            val result = JSONObject().put("title", reported.first().title).put("count", reported.size)
                .put("at", if (onStrap) due.first().atMillis else now.wall)
                .put("onStrap", onStrap).put("requested", !onStrap && requestBuzz(context))
            edit.putString(LAST_DELIVERY, result.toString())
        }
        for (row in due) {
            if (row.dailyTime == null) edit.remove(row.id)
            else edit.putString(row.id, encode(row.copy(strapAddress = null,
                atMillis = nextDaily(row.dailyTime, now.wall, ZoneId.systemDefault()))))
        }
        edit.apply()
        schedule(context, list(context))
    }

    private fun requestWristBuzz(context: Context): Boolean {
        val ble = (context.applicationContext as? NoopApplication)?.existingBleClient() ?: return false
        val live = ble.state.value
        if (!ble.activeDeviceIsWhoop || !live.connected || !live.encryptedBond) return false
        ble.buzz()
        return true
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ReminderScheduler.FIRE -> ReminderScheduler.deliver(context)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> ReminderScheduler.restore(context)
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> ReminderScheduler.restore(context, clockChanged = true)
        }
    }
}
