/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.lockscreen

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate
import java.time.LocalTime

/**
 * Steps of the day, from a sensor that counts since boot. Shared by every listener of that sensor,
 * so that the same steps are not added twice.
 */
internal object DailySteps {
    private fun prefs(context: Context, userId: Int): SharedPreferences =
        context
            .createDeviceProtectedStorageContext()
            .getSharedPreferences("extra_info_steps_$userId", Context.MODE_PRIVATE)

    /** Null when no steps were recorded today. */
    fun today(context: Context, userId: Int): Int? {
        val prefs = prefs(context, userId)
        return if (prefs.getString("day", null) == LocalDate.now().toString()) {
            prefs.getInt("steps", 0)
        } else {
            null
        }
    }

    /** Adds the steps since the last [counter] and returns the steps of the day. */
    @Synchronized
    fun record(context: Context, userId: Int, counter: Int): Int {
        val prefs = prefs(context, userId)
        val today = LocalDate.now().toString()
        val last = prefs.getInt("counter", counter)
        val sameDay = prefs.getString("day", null) == today
        val previous = if (sameDay) prefs.getInt("steps", 0) else 0
        val added = if (sameDay) (if (counter >= last) counter - last else counter) else 0
        val steps = previous + added
        val hours = (if (sameDay) readHours(prefs) else List(HOURS) { 0 }).toMutableList()
        hours[LocalTime.now().hour] += added
        prefs
            .edit()
            .putString("day", today)
            .putInt("counter", counter)
            .putInt("steps", steps)
            .putString("hours", hours.joinToString(","))
            .apply()
        return steps
    }

    fun hours(context: Context, userId: Int): List<Int> {
        val prefs = prefs(context, userId)
        return if (prefs.getString("day", null) == LocalDate.now().toString()) readHours(prefs)
        else List(HOURS) { 0 }
    }

    private fun readHours(prefs: SharedPreferences): List<Int> {
        val stored = prefs.getString("hours", null)?.split(",").orEmpty()
        return List(HOURS) { stored.getOrNull(it)?.toIntOrNull() ?: 0 }
    }

    private const val HOURS = 24
}
