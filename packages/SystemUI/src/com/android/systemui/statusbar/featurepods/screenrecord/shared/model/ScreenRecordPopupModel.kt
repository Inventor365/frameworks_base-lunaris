/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.systemui.statusbar.featurepods.screenrecord.shared.model

import com.android.systemui.screenrecord.ScreenRecordCameraFrame
import kotlinx.coroutines.flow.StateFlow

/** Popup content for the status bar screen recording island. */
sealed interface ScreenRecordPopupModel {
    data class Starting(val secondsUntilStarted: Long) : ScreenRecordPopupModel

    data class Recording(
        val startElapsedRealtimeMs: Long,
        val pausedDurationMs: Long?,
        val togglePaused: (() -> Unit)?,
        val stopRecording: () -> Unit,
        val isAudioMuted: Boolean?,
        val toggleAudioMuted: () -> Unit,
        val isCameraOn: Boolean?,
        val toggleCamera: () -> Unit,
        val cameraFrames: StateFlow<ScreenRecordCameraFrame?>,
    ) : ScreenRecordPopupModel {
        val isPaused: Boolean
            get() = pausedDurationMs != null
    }
}
