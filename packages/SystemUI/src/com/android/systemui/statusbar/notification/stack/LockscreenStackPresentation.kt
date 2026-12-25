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

package com.android.systemui.statusbar.notification.stack

import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs

object LockscreenStackPresentation {
    private const val CHANGE_THRESHOLD = 0.004f

    fun interface Listener {
        fun onPresentationChanged(clockFade: Float, controlsFade: Float)
    }

    private val listeners = CopyOnWriteArraySet<Listener>()
    private var clockFade = 0f
    private var controlsFade = 0f

    @JvmStatic
    var collapseAction: Runnable? = null

    @JvmStatic
    fun update(clock: Float, controls: Float) {
        if (!changed(clockFade, clock) && !changed(controlsFade, controls)) return
        clockFade = clock
        controlsFade = controls
        listeners.forEach { it.onPresentationChanged(clock, controls) }
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
        listener.onPresentationChanged(clockFade, controlsFade)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    private fun changed(old: Float, new: Float): Boolean =
        old != new && (new == 0f || new == 1f || abs(old - new) > CHANGE_THRESHOLD)
}
