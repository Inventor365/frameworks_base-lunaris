/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.info.shared.model

import android.graphics.drawable.Drawable
import java.time.LocalDate

sealed interface InfoModel {
    val id: String

    val isAmbient: Boolean
        get() = true

    data class Weather(
        val temperature: String,
        val condition: String,
        val low: String?,
        val high: String?,
        val feelsLike: String?,
        val icon: Drawable?,
        val forecast: List<Day>,
    ) : InfoModel {
        override val id
            get() = "weather"

        data class Day(
            val label: String,
            val low: String,
            val high: String,
            val icon: Drawable?,
        )
    }

    data class WeatherAlert(
        val alertId: String,
        val title: String,
        val description: String,
        val isSevere: Boolean,
        val source: String?,
    ) : InfoModel {
        override val id
            get() = "weather_alert_$alertId"

        override val isAmbient
            get() = false
    }

    data class Calendar(val today: LocalDate, val entries: List<Entry>) : InfoModel {
        override val id
            get() = "calendar"

        data class Entry(val title: String, val time: String)
    }

    data class Steps(val count: Int, val hours: List<Int>) : InfoModel {
        override val id
            get() = "steps"
    }
}
