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

import android.app.motioncues.MotionCuesSettings
import android.app.motioncues.MotionCuesVisualStyle
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.view.Display
import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.keyguard.WakefulnessLifecycle
import com.android.systemui.res.R
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.CommandQueue
import com.android.systemui.statusbar.policy.ConfigurationController
import com.android.systemui.statusbar.policy.KeyguardStateController
import com.android.systemui.util.sensors.AsyncSensorManager
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlin.math.roundToInt

@SysUISingleton
class MotionCuesSensorController
@Inject
constructor(
    private val context: Context,
    private val motionCuesUi: MotionCuesUi,
    private val motionCuesManager: MotionCuesManager,
    private val commandQueue: CommandQueue,
    private val userTracker: UserTracker,
    private val wakefulnessLifecycle: WakefulnessLifecycle,
    private val keyguardStateController: KeyguardStateController,
    private val configurationController: ConfigurationController,
    private val sensorManager: AsyncSensorManager,
    @Main private val handler: Handler,
    @Main private val mainExecutor: Executor,
    @Background private val backgroundHandler: Handler,
) :
    CoreStartable,
    CommandQueue.Callbacks,
    UserTracker.Callback,
    KeyguardStateController.Callback,
    ConfigurationController.ConfigurationListener {

    private data class Config(
        val userId: Int,
        val color: Int,
        val size: Int,
        val density: Int,
        val sensitivity: Int,
        val strength: Int,
        val pixelsPerDp: Float,
    ) {
        fun hasSameLayout(other: Config) =
            userId == other.userId &&
                size == other.size &&
                density == other.density &&
                pixelsPerDp == other.pixelsPerDp

        fun hasSameMotion(other: Config) =
            sensitivity == other.sensitivity && strength == other.strength
    }

    private inner class MotionListener(config: Config) : SensorEventListener {
        @Volatile var isActive = true

        private val model =
            MotionCuesMotionModel(
                pixelsPerUnit = SPEED_DP * config.pixelsPerDp * config.strength / 100f,
                deadZone = MAX_DEAD_ZONE / config.sensitivity,
            )

        override fun onSensorChanged(event: SensorEvent) {
            if (!isActive) return
            val values = event.values
            if (event.sensor.type == Sensor.TYPE_GRAVITY) {
                model.onGravity(values[0], values[1], values[2])
                return
            }
            val moved =
                model.onLinearAcceleration(
                    values[0],
                    values[1],
                    values[2],
                    event.timestamp,
                    display?.rotation ?: 0,
                )
            if (moved && isActive) motionCuesUi.updateBubblePos(model.dx, model.dy)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val display =
        context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    private val gravitySensor by lazy { sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY) }
    private val accelerationSensor by lazy {
        sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    }
    private val updateRunnable = Runnable { update() }
    private var activeConfig: Config? = null
    private var motionListener: MotionListener? = null

    private val settingsObserver =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = scheduleUpdate()
        }

    private val wakefulnessObserver =
        object : WakefulnessLifecycle.Observer {
            override fun onStartedWakingUp() = scheduleUpdate()

            override fun onStartedGoingToSleep() = scheduleUpdate()
        }

    override fun start() {
        for (key in KEYS) {
            context.contentResolver.registerContentObserver(
                Settings.System.getUriFor(key),
                false,
                settingsObserver,
                UserHandle.USER_ALL,
            )
        }
        wakefulnessLifecycle.addObserver(wakefulnessObserver)
        userTracker.addCallback(this, mainExecutor)
        commandQueue.addCallback(this)
        keyguardStateController.addCallback(this)
        configurationController.addCallback(this)
        scheduleUpdate()
    }

    override fun onUserChanged(newUser: Int, userContext: Context) = scheduleUpdate()

    override fun onKeyguardShowingChanged() = scheduleUpdate()

    override fun onDensityOrFontScaleChanged() = scheduleUpdate()

    override fun startMotionCuesSession(
        componentName: ComponentName,
        userId: Int,
        motionCuesSettings: MotionCuesSettings,
    ) = scheduleUpdate()

    override fun endMotionCuesSession() = scheduleUpdate()

    private fun scheduleUpdate() {
        handler.removeCallbacks(updateRunnable)
        handler.post(updateRunnable)
    }

    private fun update() {
        val wakefulness = wakefulnessLifecycle.wakefulness
        val isAwake =
            wakefulness == WakefulnessLifecycle.WAKEFULNESS_AWAKE ||
                wakefulness == WakefulnessLifecycle.WAKEFULNESS_WAKING
        val config =
            if (
                isAwake &&
                    !keyguardStateController.isVisible &&
                    !motionCuesManager.motionCuesUi.isStarted
            ) {
                readConfig()
            } else {
                null
            }
        val current = activeConfig
        if (config == current) return
        if (current != null && config != null && current.hasSameLayout(config)) {
            activeConfig = config
            if (current.color != config.color) applyStyle(config)
            if (!current.hasSameMotion(config)) startListening(config)
            return
        }
        stopSession()
        if (config != null) startSession(config)
    }

    private fun readConfig(): Config? {
        val userId = userTracker.userId
        if (readInt(Settings.System.MOTION_CUES_ENABLED, 0, userId) == 0) return null
        val color = readInt(Settings.System.MOTION_CUES_COLOR, DEFAULT_COLOR, userId)
        val opacity =
            readInt(Settings.System.MOTION_CUES_OPACITY, DEFAULT_OPACITY, userId).coerceIn(10, 100)
        return Config(
            userId = userId,
            color =
                Color.argb(
                    (opacity * 255 / 100f).roundToInt(),
                    Color.red(color),
                    Color.green(color),
                    Color.blue(color),
                ),
            size = readInt(Settings.System.MOTION_CUES_SIZE, DEFAULT_SIZE, userId).coerceIn(4, 24),
            density = readInt(Settings.System.MOTION_CUES_DENSITY, DENSITY_NORMAL, userId),
            sensitivity =
                readInt(Settings.System.MOTION_CUES_SENSITIVITY, DEFAULT_SENSITIVITY, userId)
                    .coerceIn(1, 10),
            strength =
                readInt(Settings.System.MOTION_CUES_STRENGTH, DEFAULT_STRENGTH, userId)
                    .coerceIn(25, 300),
            pixelsPerDp = context.resources.displayMetrics.density,
        )
    }

    private fun readInt(key: String, default: Int, userId: Int): Int =
        Settings.System.getIntForUser(context.contentResolver, key, default, userId)

    private fun startSession(config: Config) {
        if (gravitySensor == null || accelerationSensor == null) {
            Log.w(TAG, "Motion cues need gravity and linear acceleration sensors")
            return
        }

        val (horizontalSpacing, verticalSpacing) =
            when (config.density) {
                DENSITY_LOW -> 80 to 180
                DENSITY_HIGH -> 40 to 90
                else -> 60 to 140
            }
        motionCuesUi.start(
            MotionCuesSettings.Builder()
                .setHorizontalSpacingDp(horizontalSpacing)
                .setVerticalSpacingDp(verticalSpacing)
                .setMarginSizeDp(MARGIN_PERCENT)
                .setRadiusDp((config.size * config.pixelsPerDp / 2f).roundToInt())
                .build(),
            config.userId,
            context.packageName,
        )
        applyStyle(config)
        startListening(config)
        activeConfig = config
    }

    private fun applyStyle(config: Config) {
        motionCuesUi.updateMotionCuesVisualStyle(
            MotionCuesVisualStyle(config.color, R.drawable.motion_cue_dot)
        )
    }

    private fun startListening(config: Config) {
        stopListening()
        val listener = MotionListener(config)
        for (sensor in listOfNotNull(gravitySensor, accelerationSensor)) {
            sensorManager.registerListener(listener, sensor, SAMPLING_PERIOD_US, backgroundHandler)
        }
        motionListener = listener
    }

    private fun stopListening() {
        motionListener?.let {
            it.isActive = false
            sensorManager.unregisterListener(it)
        }
        motionListener = null
    }

    private fun stopSession() {
        if (activeConfig == null) return
        activeConfig = null
        stopListening()
        motionCuesUi.stop()
    }

    private companion object {
        const val TAG = "MotionCuesSensor"
        const val SAMPLING_PERIOD_US = 33_333
        const val SPEED_DP = 120f
        const val MARGIN_PERCENT = 20
        const val DEFAULT_COLOR = 0xFF808080.toInt()
        const val DEFAULT_OPACITY = 80
        const val DEFAULT_SIZE = 10
        const val DEFAULT_SENSITIVITY = 5
        const val DEFAULT_STRENGTH = 100
        const val MAX_DEAD_ZONE = 1f
        const val DENSITY_LOW = 0
        const val DENSITY_NORMAL = 1
        const val DENSITY_HIGH = 2

        val KEYS =
            listOf(
                Settings.System.MOTION_CUES_ENABLED,
                Settings.System.MOTION_CUES_COLOR,
                Settings.System.MOTION_CUES_OPACITY,
                Settings.System.MOTION_CUES_SIZE,
                Settings.System.MOTION_CUES_DENSITY,
                Settings.System.MOTION_CUES_SENSITIVITY,
                Settings.System.MOTION_CUES_STRENGTH,
            )
    }
}
