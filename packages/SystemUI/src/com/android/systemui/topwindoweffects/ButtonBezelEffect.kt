/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.topwindoweffects

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Handler
import android.os.PowerManager
import android.os.UserHandle
import android.provider.Settings.Secure
import android.view.KeyEvent
import android.view.WindowManager
import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.keyguard.WakefulnessLifecycle
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.CommandQueue
import com.android.systemui.statusbar.policy.ConfigurationController
import javax.inject.Inject
import lineageos.providers.LineageSettings

@SysUISingleton
class ButtonBezelEffect @Inject constructor(
    private val context: Context,
    private val windows: WindowManager,
    private val commands: CommandQueue,
    private val wakefulness: WakefulnessLifecycle,
    private val configuration: ConfigurationController,
    private val users: UserTracker,
    @Background private val background: Handler,
    @Main private val main: Handler,
) : CoreStartable, CommandQueue.Callbacks, WakefulnessLifecycle.Observer,
    ConfigurationController.ConfigurationListener, UserTracker.Callback {

    private data class Placement(val left: Boolean, val bias: Float, val gapDp: Int = 0)

    private val active = mutableMapOf<Int, ButtonBezelView>()
    private var wakingDevice: Int? = null
    private var power: Placement? = null
    private var volume: Placement? = null
    private val observer = object : ContentObserver(background) {
        override fun onChange(selfChange: Boolean) = readSettings()
    }

    override fun start() {
        commands.addCallback(this)
        wakefulness.addObserver(this)
        configuration.addCallback(this)
        users.addCallback(this, context.mainExecutor)
        background.post {
            val resolver = context.contentResolver
            for (key in listOf(Secure.BUTTON_BEZEL_ENABLED, Secure.POWER_BEZEL_ON_LEFT,
                    Secure.POWER_BEZEL_VERTICAL_POSITION, Secure.VOLUME_BEZEL_VERTICAL_POSITION,
                    Secure.VOLUME_BEZEL_GAP)) {
                resolver.registerContentObserver(
                    Secure.getUriFor(key), false, observer, UserHandle.USER_ALL
                )
            }
            resolver.registerContentObserver(
                LineageSettings.Secure.getUriFor(LineageSettings.Secure.VOLUME_PANEL_ON_LEFT),
                false, observer, UserHandle.USER_ALL,
            )
            readSettings()
        }
    }

    override fun onUserChanged(newUser: Int, userContext: Context) {
        clear()
        power = null
        volume = null
        background.post { readSettings() }
    }

    private fun readSettings() {
        val user = users.userId
        val resolver = context.contentResolver
        fun get(key: String, default: Int) = Secure.getIntForUser(resolver, key, default, user)

        val enabled = get(Secure.BUTTON_BEZEL_ENABLED, 0) != 0
        val powerPlacement = Placement(
            get(Secure.POWER_BEZEL_ON_LEFT, 0) != 0,
            get(Secure.POWER_BEZEL_VERTICAL_POSITION, 40).coerceIn(0, 100) / 100f,
        )
        val volumePlacement = Placement(
            LineageSettings.Secure.getIntForUser(
                resolver, LineageSettings.Secure.VOLUME_PANEL_ON_LEFT, 0, user
            ) != 0,
            get(Secure.VOLUME_BEZEL_VERTICAL_POSITION, 50).coerceIn(0, 100) / 100f,
            get(Secure.VOLUME_BEZEL_GAP, 0).coerceIn(0, 100),
        )
        main.post {
            if (user != users.userId) return@post
            power = powerPlacement.takeIf { enabled }
            volume = volumePlacement.takeIf { enabled }
            if (!enabled) clear()
        }
    }

    override fun handleSystemKey(event: KeyEvent) {
        val key = event.keyCode
        val placement = when (key) {
            KeyEvent.KEYCODE_POWER -> power
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> volume
            else -> null
        } ?: return
        val current = active[key]
        if (event.action == KeyEvent.ACTION_UP) {
            if (key == KeyEvent.KEYCODE_POWER) wakingDevice = null
            if (current != null && current.deviceId == event.deviceId) current.release()
            return
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 ||
            event.isCanceled || !ValueAnimator.areAnimatorsEnabled()) return
        val device = event.device ?: return
        if (!device.isPhysicalDevice || device.isExternal) return

        if (wakefulness.wakefulness == WakefulnessLifecycle.WAKEFULNESS_ASLEEP ||
            wakefulness.wakefulness == WakefulnessLifecycle.WAKEFULNESS_GOING_TO_SLEEP) {
            if (key == KeyEvent.KEYCODE_POWER) wakingDevice = event.deviceId
            return
        }
        show(key, event.deviceId, placement, physicalKey(event))
    }

    private fun physicalKey(event: KeyEvent): Int = when {
        event.keyCode == KeyEvent.KEYCODE_POWER -> KeyEvent.KEYCODE_POWER
        event.scanCode == SCANCODE_VOLUME_UP -> KeyEvent.KEYCODE_VOLUME_UP
        event.scanCode == SCANCODE_VOLUME_DOWN -> KeyEvent.KEYCODE_VOLUME_DOWN
        else -> event.keyCode
    }

    override fun onStartedWakingUp() {
        val device = wakingDevice ?: return
        wakingDevice = null
        if (wakefulness.lastWakeReason == PowerManager.WAKE_REASON_POWER_BUTTON &&
            ValueAnimator.areAnimatorsEnabled()) {
            show(KeyEvent.KEYCODE_POWER, device, power ?: return)
        }
    }

    private fun show(key: Int, deviceId: Int, placement: Placement, physicalKey: Int = key) {
        val view = active[key] ?: ButtonBezelView(context, deviceId) {
            active.remove(key)?.let { windows.removeView(it) }
        }.also {
            windows.addView(
                it, it.layoutFor(physicalKey, placement.left, placement.bias, placement.gapDp)
            )
            active[key] = it
        }
        view.press()
    }

    override fun onStartedGoingToSleep() {
        wakingDevice = null
        active.values.toList().forEach { it.release() }
    }

    override fun onFinishedGoingToSleep() = dismissAll()

    override fun onConfigChanged(newConfig: Configuration) = clear()

    private fun clear() {
        wakingDevice = null
        dismissAll()
    }

    private fun dismissAll() {
        if (active.isEmpty()) return
        active.values.toList().forEach { it.dismiss() }
    }

    private companion object {
        const val SCANCODE_VOLUME_DOWN = 114
        const val SCANCODE_VOLUME_UP = 115
    }
}
