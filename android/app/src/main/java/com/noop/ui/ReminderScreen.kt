package com.noop.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.SharedPreferences
import android.text.format.DateFormat
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.noop.R
import com.noop.analytics.AlarmReadback
import com.noop.reminder.Reminder
import com.noop.reminder.ReminderScheduler
import com.noop.reminder.nextDaily
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.UUID

@Composable
internal fun ReminderScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf(ReminderScheduler.list(context)) }
    var lastDelivery by remember { mutableStateOf(ReminderScheduler.lastDelivery(context)) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(context) {
        val prefs = ReminderScheduler.preferences(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            rows = ReminderScheduler.list(context)
            lastDelivery = ReminderScheduler.lastDelivery(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LazyScreenScaffold(title = stringResource(R.string.reminder_tab), subtitle = stringResource(R.string.reminder_wrist)) {
        item {
            NoopCard(tint = Palette.accent, padding = Metrics.space24) {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                    val next = rows.firstOrNull()
                    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Notifications, null, tint = Palette.accent)
                        Text(stringResource(R.string.reminder_next), modifier = Modifier.weight(1f),
                            style = NoopType.headline, color = Palette.textPrimary)
                        if (next != null && next.strapAddress == null) ReminderActions(next, { editingId = next.id }, { deletingId = next.id })
                    }
                    if (next == null) {
                        Text(stringResource(R.string.reminder_empty), style = NoopType.body, color = Palette.textSecondary)
                    } else {
                        Text(DateFormat.getTimeFormat(context).format(Date(next.atMillis)),
                            style = NoopType.display(44f), color = Palette.textPrimary)
                        Text(next.title, style = NoopType.title2, color = Palette.textPrimary)
                        val date = DateFormat.getMediumDateFormat(context).format(Date(next.atMillis))
                        Text(if (next.dailyTime == null) date else stringResource(R.string.reminder_when, date,
                            stringResource(R.string.reminder_daily)), style = NoopType.body, color = Palette.textSecondary)
                    }
                    Button(onClick = { adding = true }) {
                        Icon(Icons.Filled.Add, null)
                        Text(stringResource(R.string.reminder_add))
                    }
                }
            }
        }
        val candidate = rows.firstOrNull { it.strapAddress != null } ?: rows.firstOrNull()
        if (candidate != null) item {
            StrapReservationCard(viewModel, candidate)
        }
        if (rows.size > 1) item {
            Text(stringResource(R.string.reminder_scheduled), style = NoopType.title2, color = Palette.textPrimary)
        }
        items(rows.drop(1), key = { it.id }) { row ->
            NoopCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                        Text(row.title, style = NoopType.headline, color = Palette.textPrimary)
                        Text(stringResource(R.string.reminder_when, reminderDateLabel(row),
                            DateFormat.getTimeFormat(context).format(Date(row.atMillis))),
                            style = NoopType.subhead, color = Palette.textSecondary)
                    }
                    if (row.strapAddress == null) ReminderActions(row, { editingId = row.id }, { deletingId = row.id })
                }
            }
        }
        lastDelivery?.let { last ->
            item {
                NoopCard {
                    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space6)) {
                        Text(stringResource(when {
                            last.onStrap -> R.string.reminder_strap_due
                            last.requested -> R.string.reminder_requested
                            else -> R.string.reminder_missed
                        }),
                            style = NoopType.headline, color = Palette.textPrimary)
                        val name = if (last.count == 1) last.title else stringResource(R.string.reminder_batch, last.count)
                        Text(name, style = NoopType.body, color = Palette.textPrimary)
                        val date = Date(last.at)
                        Text(stringResource(R.string.reminder_when, DateFormat.getMediumDateFormat(context).format(date),
                            DateFormat.getTimeFormat(context).format(date)), style = NoopType.subhead, color = Palette.textSecondary)
                    }
                }
            }
        }
    }
    val editing = rows.find { it.id == editingId }
    if (adding || editing != null) {
        ReminderEditor(editing, onClose = {
            adding = false
            editingId = null
        })
    }
    rows.find { it.id == deletingId }?.let { row ->
        AlertDialog(onDismissRequest = { deletingId = null },
            title = { Text(stringResource(R.string.reminder_delete_named, row.title)) },
            confirmButton = { TextButton(onClick = {
                ReminderScheduler.remove(context, row.id)
                deletingId = null
            }) { Text(stringResource(R.string.reminder_delete)) } },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}

@Composable
private fun StrapReservationCard(viewModel: AppViewModel, row: Reminder) {
    val context = LocalContext.current
    val reserved = row.strapAddress != null
    var confirmAddress by remember(row) { mutableStateOf<String?>(null) }
    var message by remember(row) { mutableStateOf<Int?>(null) }
    val action = stringResource(if (reserved) R.string.reminder_strap_release else R.string.reminder_strap_send)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space6)) {
            Text(stringResource(R.string.reminder_strap_heading), style = NoopType.headline, color = Palette.textPrimary)
            Text(if (reserved) stringResource(R.string.reminder_strap_pending, row.title,
                DateFormat.getTimeFormat(context).format(Date(row.atMillis)))
                else stringResource(R.string.reminder_strap_help), style = NoopType.body, color = Palette.textSecondary)
            if (reserved) StrapReadbackStatus(row)
            TextButton(onClick = {
                val address = viewModel.ble.reminderStrapAddress
                when {
                    address == null || (reserved && address != row.strapAddress) -> message = R.string.reminder_strap_connect
                    !reserved && (viewModel.smartAlarmEnabled.value || viewModel.buzzWhoop4Enabled.value) ->
                        message = R.string.reminder_strap_wake
                    else -> {
                        message = null
                        confirmAddress = address
                    }
                }
            }) { Text(action) }
            message?.let { Text(stringResource(it), style = NoopType.body, color = Palette.textSecondary) }
        }
    }
    confirmAddress?.let { address ->
        val scheduled = Date(row.atMillis)
        val whenText = stringResource(R.string.reminder_when, DateFormat.getMediumDateFormat(context).format(scheduled),
            DateFormat.getTimeFormat(context).format(scheduled))
        AlertDialog(onDismissRequest = { confirmAddress = null },
            title = { Text(action) },
            text = { Text(stringResource(if (reserved) R.string.reminder_strap_confirm_release else R.string.reminder_strap_confirm,
                row.title, whenText)) },
            confirmButton = { TextButton(onClick = {
                val sent = if (reserved) viewModel.releaseReminderFromStrap(row)
                    else viewModel.reserveReminderOnStrap(row, address)
                confirmAddress = null
                if (!sent) message = R.string.reminder_strap_changed
            }) { Text(action) } },
            dismissButton = { TextButton(onClick = { confirmAddress = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}

@Composable
private fun StrapReadbackStatus(row: Reminder) {
    val prefs = NoopPrefs.of(LocalContext.current)
    fun observedStatus(): Int {
        val sent = prefs.getLong("alarm.lastArmSentEpoch", 0)
        val sentAt = prefs.getLong("alarm.lastArmAt", 0)
        val reportedAt = prefs.getLong("alarm.lastReportedAt", 0)
        if (sent != row.atMillis / 1000 || sentAt < row.strapRequestedAt || reportedAt == 0L ||
            prefs.getString("alarm.lastArmAddress", null) != row.strapAddress) return R.string.reminder_strap_unverified
        val verdict = AlarmReadback.verdict(sent, prefs.getLong("alarm.lastReportedEpoch", 0),
            prefs.getString("alarm.lastArmDeviceId", null), prefs.getString("alarm.lastReportedDeviceId", null),
            toleranceS = 0, sentAt = sentAt, reportedAt = reportedAt)
        return when (verdict) {
            AlarmReadback.Verdict.MATCHES -> R.string.reminder_strap_matches
            AlarmReadback.Verdict.MISMATCH -> R.string.reminder_strap_mismatch
            else -> R.string.reminder_strap_unverified
        }
    }
    var status by remember(row, prefs) { mutableStateOf(observedStatus()) }
    DisposableEffect(row, prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key?.startsWith("alarm.last") == true) status = observedStatus()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        status = observedStatus()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Text(stringResource(status), style = NoopType.subhead, color = Palette.textSecondary)
}

@Composable
private fun ReminderActions(row: Reminder, onEdit: () -> Unit, onDelete: () -> Unit) {
    IconButton(onClick = onEdit) {
        Icon(Icons.Filled.Edit, stringResource(R.string.reminder_edit_named, row.title), tint = Palette.textSecondary)
    }
    IconButton(onClick = onDelete) {
        Icon(Icons.Filled.DeleteOutline, stringResource(R.string.reminder_delete_named, row.title), tint = Palette.textSecondary)
    }
}

@Composable
private fun reminderDateLabel(row: Reminder): String =
    if (row.dailyTime != null) stringResource(R.string.reminder_daily)
    else DateFormat.getMediumDateFormat(LocalContext.current).format(Date(row.atMillis))

private enum class ReminderMode(val label: Int) {
    Delay(R.string.reminder_delay), Once(R.string.reminder_once), Daily(R.string.reminder_daily)
}

@Composable
private fun ReminderEditor(existing: Reminder?, onClose: () -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val initial = remember(existing?.id) {
        Instant.ofEpochMilli(existing?.atMillis ?: System.currentTimeMillis() + 3_600_000L).atZone(zone)
    }
    var mode by rememberSaveable { mutableStateOf(when {
        existing == null -> ReminderMode.Delay
        existing.dailyTime != null -> ReminderMode.Daily
        else -> ReminderMode.Once
    }) }
    var title by rememberSaveable { mutableStateOf(existing?.title.orEmpty()) }
    var minutes by rememberSaveable { mutableStateOf("60") }
    var day by rememberSaveable { mutableStateOf(initial.toLocalDate().toEpochDay()) }
    var minuteOfDay by rememberSaveable {
        mutableStateOf((existing?.dailyTime ?: initial.toLocalTime()).toSecondOfDay() / 60)
    }
    var invalidTime by rememberSaveable(mode, day, minuteOfDay) { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(day)
    val time = LocalTime.ofSecondOfDay(minuteOfDay * 60L)
    val duration = minutes.toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(if (existing == null) R.string.reminder_add else R.string.reminder_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true,
                    label = { Text(stringResource(R.string.reminder_name)) }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Metrics.space6)) {
                    ReminderMode.entries.forEach { option ->
                        FilterChip(selected = option == mode, onClick = { mode = option },
                            label = { Text(stringResource(option.label)) })
                    }
                }
                if (mode == ReminderMode.Delay) {
                    OutlinedTextField(value = minutes, onValueChange = { minutes = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, label = { Text(stringResource(R.string.reminder_minutes)) },
                        modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                        listOf(15, 30, 60).forEach { preset ->
                            FilterChip(selected = duration == preset, onClick = { minutes = preset.toString() },
                                label = { Text(stringResource(R.string.reminder_preset, preset)) })
                        }
                    }
                } else {
                    if (mode == ReminderMode.Once) {
                        TextButton(onClick = {
                            DatePickerDialog(context, { _, y, m, d -> day = LocalDate.of(y, m + 1, d).toEpochDay() },
                                date.year, date.monthValue - 1, date.dayOfMonth).apply {
                                datePicker.minDate = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
                            }.show()
                        }) { Text(DateFormat.getMediumDateFormat(context).format(Date.from(date.atStartOfDay(zone).toInstant()))) }
                    }
                    TextButton(onClick = {
                        TimePickerDialog(context, { _, h, m -> minuteOfDay = h * 60 + m },
                            time.hour, time.minute, DateFormat.is24HourFormat(context)).show()
                    }) { Text(DateFormat.getTimeFormat(context).format(Date.from(date.atTime(time).atZone(zone).toInstant()))) }
                    if (invalidTime) Text(stringResource(R.string.reminder_future), color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                }
                Text(stringResource(R.string.reminder_delivery), style = NoopType.footnote, color = Palette.textSecondary)
            }
        },
        confirmButton = {
            TextButton(enabled = mode != ReminderMode.Delay || duration != null, onClick = {
                val now = ReminderScheduler.clock(context)
                val id = existing?.id ?: UUID.randomUUID().toString()
                val name = title.trim().ifEmpty { context.getString(R.string.reminder_default_title) }
                val reminder = when (mode) {
                    ReminderMode.Delay -> {
                        val delay = requireNotNull(duration) * 60_000L
                        Reminder(id, name, now.wall + delay, elapsedDeadline = now.elapsed + delay, bootCount = now.bootCount)
                    }
                    ReminderMode.Once -> {
                        if (existing != null && existing.dailyTime == null && date == initial.toLocalDate() &&
                            time == initial.toLocalTime().withSecond(0).withNano(0)) existing.copy(title = name)
                        else Reminder(id, name, date.atTime(time).atZone(zone).toInstant().toEpochMilli())
                    }
                    ReminderMode.Daily -> Reminder(id, name, nextDaily(time, now.wall, zone), dailyTime = time)
                }
                if (reminder.dueAt(now) <= now.wall) invalidTime = true
                else {
                    ReminderScheduler.save(context, reminder)
                    onClose()
                }
            }) { Text(stringResource(R.string.reminder_save)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(android.R.string.cancel)) } },
    )
}
