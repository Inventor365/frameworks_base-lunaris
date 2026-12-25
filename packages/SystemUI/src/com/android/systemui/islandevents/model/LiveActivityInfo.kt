/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.islandevents.model

import android.graphics.drawable.Drawable
import com.android.systemui.islandevents.shared.LiveActivityText
import com.android.systemui.islandevents.shared.LiveActivityType

data class LiveTrackSegment(val weight: Float, val color: Int)

data class LiveTrackPoint(val position: Float, val color: Int)

data class LiveActivityInfo(
    val type: LiveActivityType,
    val content: LiveActivityText,
    val progress: Float? = null,
    val indeterminate: Boolean = false,
    val segments: List<LiveTrackSegment> = emptyList(),
    val points: List<LiveTrackPoint> = emptyList(),
    val arrivalTimeMs: Long? = null,
    val image: Drawable? = null,
    val isImageGlyph: Boolean = false,
    val trackerIcon: Drawable? = null,
) {
    fun withoutDrawables() = copy(image = null, trackerIcon = null)
}
