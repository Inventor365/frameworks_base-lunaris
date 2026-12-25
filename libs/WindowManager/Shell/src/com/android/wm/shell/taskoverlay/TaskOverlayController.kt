/*
 * Copyright (C) 2024-2026 Lunaris AOSP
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

package com.android.wm.shell.taskoverlay

import android.app.ActivityManager.RunningTaskInfo
import android.util.Log
import android.view.SurfaceControl
import com.android.wm.shell.ShellTaskOrganizer
import com.android.wm.shell.common.ShellExecutor
import java.util.concurrent.Executor

class TaskOverlayController(
    private val organizer: ShellTaskOrganizer,
    private val shellExecutor: ShellExecutor,
) {
    interface Callback {
        fun onTaskInfoChanged(taskInfo: RunningTaskInfo)

        fun onTaskVanished()
    }

    fun getTaskInfo(taskId: Int): RunningTaskInfo? = organizer.getRunningTaskInfo(taskId)

    fun attach(
        taskId: Int,
        surface: SurfaceControl,
        callbackExecutor: Executor,
        callback: Callback,
    ): AutoCloseable {
        val attachment = Attachment(taskId, surface, callbackExecutor, callback)
        attachment.start()
        return attachment
    }

    private inner class Attachment(
        private val taskId: Int,
        private val surface: SurfaceControl,
        private val callbackExecutor: Executor,
        private val callback: Callback,
    ) :
        ShellTaskOrganizer.TaskAppearedListener,
        ShellTaskOrganizer.TaskInfoChangedListener,
        ShellTaskOrganizer.TaskVanishedListener,
        AutoCloseable {
        @Volatile private var closed = false

        fun start() {
            organizer.addTaskAppearedListener(this)
            organizer.addTaskInfoChangedListener(this)
            organizer.addTaskVanishedListener(this)
            shellExecutor.execute { reparent() }
        }

        override fun onTaskAppeared(taskInfo: RunningTaskInfo, leash: SurfaceControl) {
            if (taskInfo.taskId != taskId) return
            shellExecutor.execute { reparent() }
            notifyCallback { onTaskInfoChanged(taskInfo) }
        }

        override fun onTaskInfoChanged(taskInfo: RunningTaskInfo) {
            if (taskInfo.taskId == taskId) notifyCallback { onTaskInfoChanged(taskInfo) }
        }

        override fun onTaskVanished(taskInfo: RunningTaskInfo) {
            if (taskInfo.taskId == taskId) notifyCallback { onTaskVanished() }
        }

        override fun close() {
            closed = true
            organizer.removeTaskAppearedListener(this)
            organizer.removeTaskInfoChangedListener(this)
            organizer.removeTaskVanishedListener(this)
            shellExecutor.execute {
                if (surface.isValid) {
                    SurfaceControl.Transaction().use { it.remove(surface).apply() }
                }
            }
        }

        private fun reparent() {
            if (closed || !surface.isValid) return
            SurfaceControl.Transaction().use {
                try {
                    organizer.reparentChildSurfaceToTask(taskId, surface, it)
                    it.setLayer(surface, OVERLAY_LAYER).show(surface).apply()
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Unable to attach overlay to task $taskId", e)
                }
            }
        }

        private fun notifyCallback(action: Callback.() -> Unit) {
            callbackExecutor.execute { if (!closed) callback.action() }
        }
    }

    private companion object {
        const val TAG = "TaskOverlayController"
        const val OVERLAY_LAYER = 10000
    }
}
