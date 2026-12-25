/*
 * Copyright (C) 2026 Lunaris AOSP
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.motioncues

import android.view.Surface
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

class MotionCuesMotionModel(private val pixelsPerUnit: Float, private val deadZone: Float) {
    var dx = 0f
        private set

    var dy = 0f
        private set

    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var hasGravity = false
    private var lastTimestampNs = 0L
    private var lateral = 0f
    private var forward = 0f
    private var velocityX = 0f
    private var velocityY = 0f

    fun onGravity(x: Float, y: Float, z: Float) {
        val length = sqrt(x * x + y * y + z * z)
        if (length < MIN_GRAVITY) return
        gravityX = x / length
        gravityY = y / length
        gravityZ = z / length
        hasGravity = true
    }

    fun onLinearAcceleration(
        x: Float,
        y: Float,
        z: Float,
        timestampNs: Long,
        rotation: Int,
    ): Boolean {
        dx = 0f
        dy = 0f
        if (!hasGravity) return false
        val dt = (timestampNs - lastTimestampNs) / NANOS_PER_SECOND
        val isFirst = lastTimestampNs == 0L
        lastTimestampNs = timestampNs
        if (isFirst || dt <= 0f) return false
        if (dt > MAX_STEP_SECONDS) {
            lateral = 0f
            forward = 0f
            velocityX = 0f
            velocityY = 0f
            return false
        }

        val vertical = x * gravityX + y * gravityY + z * gravityZ
        val horizontalX = x - vertical * gravityX
        val horizontalY = y - vertical * gravityY
        val horizontalZ = z - vertical * gravityZ

        val screenX =
            when (rotation) {
                Surface.ROTATION_0 -> 1f
                Surface.ROTATION_180 -> -1f
                else -> 0f
            }
        val screenY =
            when (rotation) {
                Surface.ROTATION_90 -> -1f
                Surface.ROTATION_270 -> 1f
                else -> 0f
            }
        val tilt = screenX * gravityX + screenY * gravityY
        var rightX = screenX - tilt * gravityX
        var rightY = screenY - tilt * gravityY
        var rightZ = -tilt * gravityZ
        val rightLength = sqrt(rightX * rightX + rightY * rightY + rightZ * rightZ)

        var targetLateral = 0f
        var targetForward = 0f
        if (rightLength >= MIN_RIGHT_AXIS) {
            rightX /= rightLength
            rightY /= rightLength
            rightZ /= rightLength
            val forwardX = gravityY * rightZ - gravityZ * rightY
            val forwardY = gravityZ * rightX - gravityX * rightZ
            val forwardZ = gravityX * rightY - gravityY * rightX
            targetLateral = horizontalX * rightX + horizontalY * rightY + horizontalZ * rightZ
            targetForward =
                horizontalX * forwardX + horizontalY * forwardY + horizontalZ * forwardZ
        }

        val smoothing = 1f - exp(-dt / SMOOTHING_SECONDS)
        lateral += (targetLateral - lateral) * smoothing
        forward += (targetForward - forward) * smoothing

        val magnitude = hypot(lateral, forward)
        val scale =
            if (magnitude > deadZone) {
                (magnitude - deadZone).coerceAtMost(MAX_ACCELERATION) / magnitude
            } else {
                0f
            }
        val decay = exp(-dt / SETTLE_SECONDS)
        velocityX = velocityX * decay - lateral * scale * (1f - decay)
        velocityY = velocityY * decay + forward * scale * (1f - decay)

        if (scale == 0f && hypot(velocityX, velocityY) < MIN_VELOCITY) {
            velocityX = 0f
            velocityY = 0f
        }
        dx = velocityX * pixelsPerUnit * dt
        dy = velocityY * pixelsPerUnit * dt
        return dx != 0f || dy != 0f
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000f
        const val MIN_GRAVITY = 1f
        const val MIN_RIGHT_AXIS = 0.2f
        const val MAX_STEP_SECONDS = 0.25f
        const val SMOOTHING_SECONDS = 0.25f
        const val SETTLE_SECONDS = 0.6f
        const val MAX_ACCELERATION = 4f
        const val MIN_VELOCITY = 0.03f
    }
}
