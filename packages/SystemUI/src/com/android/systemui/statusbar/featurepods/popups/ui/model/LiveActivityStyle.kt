/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.popups.ui.model

import com.android.systemui.islandevents.model.LiveActivityInfo
import com.android.systemui.islandevents.shared.LiveStage
import com.android.systemui.res.R

internal val LiveStage.labelRes: Int
    get() =
        when (this) {
            LiveStage.Confirmed -> R.string.lunaris_bar_live_confirmed
            LiveStage.Preparing -> R.string.lunaris_bar_live_preparing
            LiveStage.OnTheWay -> R.string.lunaris_bar_live_on_the_way
            LiveStage.Delivered -> R.string.lunaris_bar_live_delivered
            LiveStage.Finding -> R.string.lunaris_bar_live_finding
            LiveStage.PickingUp -> R.string.lunaris_bar_live_picking_up
            LiveStage.InTrip -> R.string.lunaris_bar_live_in_trip
            LiveStage.Arrived -> R.string.lunaris_bar_live_arrived
        }

internal val LiveStage.fraction: Float
    get() =
        when (this) {
            LiveStage.Confirmed -> 0f
            LiveStage.Preparing -> 1f / 3f
            LiveStage.OnTheWay -> 2f / 3f
            LiveStage.Delivered -> 1f
            LiveStage.Finding -> 0f
            LiveStage.PickingUp -> 0.28f
            LiveStage.Arrived -> 0.5f
            LiveStage.InTrip -> 0.76f
        }

internal val LiveStage.isMoving: Boolean
    get() = this == LiveStage.OnTheWay || this == LiveStage.PickingUp || this == LiveStage.InTrip

internal val LiveActivityInfo.trackFraction: Float?
    get() = (progress ?: content.stage?.fraction)?.coerceIn(0f, 1f)
