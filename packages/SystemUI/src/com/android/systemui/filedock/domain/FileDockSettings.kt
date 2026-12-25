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

package com.android.systemui.filedock.domain

import android.database.ContentObserver
import android.os.UserHandle
import android.provider.Settings
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.util.settings.SecureSettings
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@SysUISingleton
class FileDockSettings @Inject constructor(
    private val secureSettings: SecureSettings,
    @Main private val mainExecutor: Executor,
) {
    companion object {
        const val KEY_ENABLED = Settings.Secure.FILE_DOCK_ENABLED
        const val KEY_SIDE = Settings.Secure.FILE_DOCK_SIDE
        const val KEY_AUTO_DIM = Settings.Secure.FILE_DOCK_AUTO_DIM
        const val KEY_AUTO_DIM_TIMEOUT = Settings.Secure.FILE_DOCK_AUTO_DIM_TIMEOUT
        const val KEY_AUTO_DIM_OPACITY = Settings.Secure.FILE_DOCK_AUTO_DIM_OPACITY
        const val KEY_GAMING_MODE_ACTIVE = "ax_gaming_mode_active"

        const val SIDE_RIGHT = 0
        const val SIDE_LEFT = 1

        private const val DEFAULT_AUTO_DIM_TIMEOUT_SECONDS = 5
        private const val DEFAULT_AUTO_DIM_OPACITY_PERCENT = 20
    }

    data class AutoDim(val delayMs: Long, val alpha: Float)

    private val _isEnabled = MutableStateFlow(false)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    private val _side = MutableStateFlow(SIDE_RIGHT)
    val side: StateFlow<Int> = _side.asStateFlow()

    private val _autoDim = MutableStateFlow<AutoDim?>(null)
    val autoDim: StateFlow<AutoDim?> = _autoDim.asStateFlow()

    private val _isGaming = MutableStateFlow(false)
    val isGaming: StateFlow<Boolean> = _isGaming.asStateFlow()

    private val settingsObserver =
        object : ContentObserver(mainExecutor, 0) {
            override fun onChange(selfChange: Boolean) {
                refresh()
            }
        }

    private var initialized = false

    fun init() {
        if (initialized) return
        initialized = true
        refresh()
        secureSettings.registerContentObserverForUserSync(
            KEY_ENABLED, false, settingsObserver, UserHandle.USER_ALL,
        )
        secureSettings.registerContentObserverForUserSync(
            KEY_SIDE, false, settingsObserver, UserHandle.USER_ALL,
        )
        secureSettings.registerContentObserverForUserSync(
            KEY_AUTO_DIM, false, settingsObserver, UserHandle.USER_ALL,
        )
        secureSettings.registerContentObserverForUserSync(
            KEY_AUTO_DIM_TIMEOUT, false, settingsObserver, UserHandle.USER_ALL,
        )
        secureSettings.registerContentObserverForUserSync(
            KEY_AUTO_DIM_OPACITY, false, settingsObserver, UserHandle.USER_ALL,
        )
        secureSettings.registerContentObserverForUserSync(
            KEY_GAMING_MODE_ACTIVE, false, settingsObserver, UserHandle.USER_ALL,
        )
    }

    /** Re-reads the values for the current user, e.g. after a user switch. */
    fun refresh() {
        _isEnabled.value =
            secureSettings.getIntForUser(KEY_ENABLED, 0, UserHandle.USER_CURRENT) == 1
        _side.value =
            if (secureSettings.getIntForUser(KEY_SIDE, SIDE_RIGHT, UserHandle.USER_CURRENT) ==
                SIDE_LEFT) SIDE_LEFT else SIDE_RIGHT
        _autoDim.value = readAutoDim()
        _isGaming.value =
            secureSettings.getIntForUser(KEY_GAMING_MODE_ACTIVE, 0, UserHandle.USER_CURRENT) == 1
    }

    private fun readAutoDim(): AutoDim? {
        if (secureSettings.getIntForUser(KEY_AUTO_DIM, 0, UserHandle.USER_CURRENT) != 1) return null
        val timeoutSeconds = secureSettings.getIntForUser(
            KEY_AUTO_DIM_TIMEOUT, DEFAULT_AUTO_DIM_TIMEOUT_SECONDS, UserHandle.USER_CURRENT)
        val opacityPercent = secureSettings.getIntForUser(
            KEY_AUTO_DIM_OPACITY, DEFAULT_AUTO_DIM_OPACITY_PERCENT, UserHandle.USER_CURRENT)
        return AutoDim(timeoutSeconds * 1000L, opacityPercent / 100f)
    }
}
