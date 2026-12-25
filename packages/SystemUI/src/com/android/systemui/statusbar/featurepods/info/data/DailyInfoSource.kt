/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.info.data

import android.content.ContentUris
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.Log
import com.android.systemui.broadcast.BroadcastDispatcher
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.lockscreen.DailySteps
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.featurepods.info.shared.model.InfoModel
import com.android.systemui.utils.coroutines.flow.conflatedCallbackFlow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

class DailyInfoSource
@Inject
constructor(
    @Application private val context: Context,
    @Background private val bgDispatcher: CoroutineDispatcher,
    @Background private val bgHandler: Handler,
    private val broadcastDispatcher: BroadcastDispatcher,
    private val userTracker: UserTracker,
) {
    private class Appointment(
        val title: String,
        val begin: Long,
        val end: Long,
        val allDay: Boolean,
    )

    fun calendar(): Flow<InfoModel.Calendar> =
        flow {
                var day: LocalDate? = null
                var appointments = emptyList<Appointment>()
                merge(
                        userContentChanges(
                                context,
                                broadcastDispatcher,
                                userTracker,
                                CalendarContract.CONTENT_URI,
                            )
                            .map { true },
                        minuteTicks(broadcastDispatcher).map { false },
                    )
                    .collect { changed ->
                        val today = LocalDate.now()
                        if (changed || day != today) {
                            day = today
                            appointments = withContext(bgDispatcher) { queryAppointments(today) }
                        }
                        val now = System.currentTimeMillis()
                        emit(
                            InfoModel.Calendar(
                                today,
                                appointments
                                    .filter { it.end > now }
                                    .take(MAX_ENTRIES)
                                    .map { InfoModel.Calendar.Entry(it.title, timeOf(it, today)) },
                            )
                        )
                    }
            }
            .distinctUntilChanged()

    fun steps(): Flow<InfoModel.Steps> {
        val sensorManager = context.getSystemService(SensorManager::class.java)
        val sensor =
            sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return emptyFlow()
        return merge(stepCounts(sensorManager, sensor), minuteTicks(broadcastDispatcher))
            .onStart { emit(Unit) }
            .map {
                val userId = userTracker.userId
                InfoModel.Steps(
                    DailySteps.today(context, userId) ?: 0,
                    DailySteps.hours(context, userId),
                )
            }
            .distinctUntilChanged()
            .flowOn(bgDispatcher)
    }

    private fun timeOf(appointment: Appointment, today: LocalDate): String {
        val date =
            Instant.ofEpochMilli(appointment.begin).atZone(ZoneId.systemDefault()).toLocalDate()
        val time =
            if (appointment.allDay) ""
            else DateFormat.getTimeFormat(userTracker.userContext).format(Date(appointment.begin))
        if (!date.isAfter(today)) return time
        val weekday = DateTimeFormatter.ofPattern("EEE", Locale.getDefault()).format(date)
        return "$weekday $time".trim()
    }

    private fun queryAppointments(today: LocalDate): List<Appointment> {
        val zone = ZoneId.systemDefault()
        fun startOf(day: LocalDate): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()
        fun localDay(utc: Long): Long =
            startOf(LocalDate.ofEpochDay(TimeUnit.MILLISECONDS.toDays(utc)))
        val tomorrow = startOf(today.plusDays(1))
        val uri =
            CalendarContract.Instances.CONTENT_URI.buildUpon()
                .also {
                    ContentUris.appendId(it, startOf(today))
                    ContentUris.appendId(it, startOf(today.plusDays(2)))
                }
                .build()

        return try {
            userTracker.userContentResolver
                .query(
                    uri,
                    arrayOf(
                        CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN,
                        CalendarContract.Instances.END,
                        CalendarContract.Instances.ALL_DAY,
                    ),
                    "${CalendarContract.Instances.VISIBLE}=1 AND " +
                        "${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=" +
                        CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                    null,
                    null,
                )
                ?.use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            val allDay = c.getInt(3) == 1
                            val title = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                            add(
                                Appointment(
                                    title = title,
                                    begin = c.getLong(1).let { if (allDay) localDay(it) else it },
                                    end = c.getLong(2).let { if (allDay) localDay(it) else it },
                                    allDay = allDay,
                                )
                            )
                        }
                    }
                }
                .orEmpty()
                .sortedWith(compareBy({ it.begin >= tomorrow }, { it.allDay }, { it.begin }))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read the calendar", e)
            emptyList()
        }
    }

    private fun stepCounts(sensorManager: SensorManager, sensor: Sensor): Flow<Unit> =
        conflatedCallbackFlow {
            val listener =
                object : SensorEventListener {
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

                    override fun onSensorChanged(event: SensorEvent) {
                        val counter = event.values.firstOrNull()?.toInt() ?: return
                        DailySteps.record(context, userTracker.userId, counter)
                        trySend(Unit)
                    }
                }
            sensorManager.registerListener(
                listener,
                sensor,
                SensorManager.SENSOR_DELAY_NORMAL,
                STEP_LATENCY_US,
                bgHandler,
            )
            awaitClose { sensorManager.unregisterListener(listener) }
        }

    private companion object {
        const val TAG = "DailyInfoSource"
        const val MAX_ENTRIES = 3
        const val STEP_LATENCY_US = 60_000_000
    }
}
