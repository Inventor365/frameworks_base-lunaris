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

package com.android.systemui.screenrecord

import android.app.ActivityManager.RunningTaskInfo
import android.app.ActivityTaskManager.INVALID_TASK_ID
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.SurfaceControlViewHost
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewRootImpl
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import android.window.InputTransferToken
import androidx.compose.ui.platform.ComposeView
import com.android.compose.theme.PlatformTheme
import com.android.systemui.compose.ComposeInitializer
import com.android.systemui.res.R
import com.android.wm.shell.dagger.HasWMComponent
import com.android.wm.shell.taskoverlay.TaskOverlayController
import kotlin.math.abs
import kotlin.math.roundToInt

class ScreenRecordMarkupOverlay(
    private val context: Context,
    private val appContext: Context,
    private val displayId: Int,
    private val taskId: Int,
    private val onTogglePaused: Runnable,
) : ScreenRecordMarkupActions {
    private val handler = Handler(Looper.getMainLooper())
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val state = ScreenRecordMarkupState()
    private var active = false
    private var receiverRegistered = false
    private var displayListenerRegistered = false
    private var windowManager: WindowManager? = null
    private var canvasView: ScreenRecordMarkupCanvas? = null
    private var canvasHost: CanvasHost? = null
    private var panel: Panel? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_USER_SWITCHED) hide()
                else selectTool(MarkupTool.NONE)
            }
        }

    private val displayListener =
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}

            override fun onDisplayRemoved(id: Int) {
                if (id == displayId) hide()
            }

            override fun onDisplayChanged(id: Int) {
                if (id == displayId) updatePanelPosition()
            }
        }

    fun show() {
        if (active) return
        active = true
        try {
            val display = checkNotNull(displayManager.getDisplay(displayId))
            val windowContext =
                context
                    .createDisplayContext(display)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            val manager = windowContext.getSystemService(WindowManager::class.java)
            windowManager = manager
            val canvas = ScreenRecordMarkupCanvas(windowContext, state, ::onMarksChanged)
            canvasView = canvas
            canvasHost =
                if (taskId == INVALID_TASK_ID) WindowCanvasHost(canvas, manager)
                else TaskCanvasHost(canvas, windowContext, display)
            canvasHost?.attach()
            addPanel(windowContext, manager)
            displayManager.registerDisplayListener(displayListener, handler)
            displayListenerRegistered = true
            context.registerReceiver(
                receiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                    addAction(Intent.ACTION_USER_SWITCHED)
                },
                Context.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
            selectTool(MarkupTool.NONE)
        } catch (e: Exception) {
            Log.w(TAG, "Markup unavailable", e)
            hide()
            Toast.makeText(context, R.string.screenrecord_markup_unavailable, Toast.LENGTH_LONG)
                .show()
        }
    }

    fun hide() {
        if (Looper.myLooper() != handler.looper) {
            handler.post { hide() }
            return
        }
        active = false
        if (receiverRegistered) context.unregisterReceiver(receiver)
        receiverRegistered = false
        if (displayListenerRegistered) displayManager.unregisterDisplayListener(displayListener)
        displayListenerRegistered = false
        panel?.let { windowManager?.removeViewImmediate(it) }
        canvasHost?.detach()
        panel = null
        panelParams = null
        canvasHost = null
        canvasView = null
        windowManager = null
        state.tool = MarkupTool.NONE
    }

    override fun selectTool(tool: MarkupTool) {
        state.tool = tool
        val view = canvasView ?: return
        if (tool == MarkupTool.NONE) view.finishStroke()
        updateCanvasVisibility()
        view.updateGestureExclusion()
        canvasHost?.setTouchable(tool != MarkupTool.NONE)
    }

    override fun togglePaused() = onTogglePaused.run()

    fun setPaused(paused: Boolean) {
        state.paused = paused
    }

    override fun undo() {
        canvasView?.undo()
    }

    override fun clear() {
        canvasView?.clear()
    }

    private fun onMarksChanged() {
        state.hasMarks = canvasView?.isEmpty == false
        updateCanvasVisibility()
    }

    private fun updateCanvasVisibility() {
        val view = canvasView ?: return
        view.visibility =
            if (state.tool == MarkupTool.NONE && view.isEmpty) View.GONE else View.VISIBLE
    }

    private fun addPanel(windowContext: Context, manager: WindowManager) {
        val view =
            Panel(
                object : ContextWrapper(windowContext) {
                    override fun getApplicationContext(): Context = appContext
                }
            )
        val params =
            overlayParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                "Screen recording markup tools",
            )
        val bounds = availableBounds(manager)
        params.x = bounds.centerX() - view.dp(PANEL_WIDTH_DP) / 2
        params.y = bounds.bottom - view.dp(PANEL_BOTTOM_OFFSET_DP)
        excludeFromCapture(view)
        manager.addView(view, params)
        panel = view
        panelParams = params
        view.addOnLayoutChangeListener { _, left, top, right, bottom, oldL, oldT, oldR, oldB ->
            val width = right - left
            val oldWidth = oldR - oldL
            if (width == oldWidth && bottom - top == oldB - oldT) return@addOnLayoutChangeListener
            if (oldWidth > 0 && !view.isLayoutRtl) params.x += oldWidth - width
            view.post { updatePanelPosition() }
        }
    }

    private fun overlayParams(width: Int, height: Int, windowTitle: String) =
        WindowManager.LayoutParams(
                width,
                height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
                gravity = Gravity.TOP or Gravity.LEFT
                fitInsetsTypes = 0
                title = windowTitle
                setTrustedOverlay()
            }

    private fun excludeFromCapture(view: View) {
        val callback =
            object : ViewRootImpl.SurfaceChangedCallback {
                override fun surfaceCreated(transaction: SurfaceControl.Transaction) {
                    apply(transaction)
                }

                override fun surfaceReplaced(transaction: SurfaceControl.Transaction) {
                    apply(transaction)
                }

                override fun surfaceDestroyed() {}

                private fun apply(transaction: SurfaceControl.Transaction) {
                    val surface = view.viewRootImpl?.surfaceControl ?: return
                    if (surface.isValid) transaction.setSkipScreenshot(surface, true)
                }
            }
        view.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.viewRootImpl?.addSurfaceChangedCallback(callback)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    v.viewRootImpl?.removeSurfaceChangedCallback(callback)
                }
            }
        )
    }

    private fun availableBounds(manager: WindowManager): Rect {
        val metrics = manager.currentWindowMetrics
        val insets =
            metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
        return Rect(
            insets.left,
            insets.top,
            metrics.bounds.width() - insets.right,
            metrics.bounds.height() - insets.bottom,
        )
    }

    private fun updatePanelPosition() {
        val view = panel ?: return
        val params = panelParams ?: return
        val manager = windowManager ?: return
        if (!view.isAttachedToWindow) return
        val bounds = availableBounds(manager)
        params.x = params.x.coerceIn(bounds.left, maxOf(bounds.left, bounds.right - view.width))
        params.y = params.y.coerceIn(bounds.top, maxOf(bounds.top, bounds.bottom - view.height))
        manager.updateViewLayout(view, params)
    }

    private interface CanvasHost {
        fun attach()

        fun setTouchable(touchable: Boolean)

        fun detach()
    }

    private fun WindowManager.LayoutParams.updateTouchable(touchable: Boolean) {
        val notTouchable = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        flags = if (touchable) flags and notTouchable.inv() else flags or notTouchable
    }

    private inner class WindowCanvasHost(
        private val view: View,
        private val manager: WindowManager,
    ) : CanvasHost {
        private var added = false
        private val params =
            overlayParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    CANVAS_TITLE,
                )
                .apply {
                    flags =
                        flags or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    privateFlags =
                        privateFlags or
                            WindowManager.LayoutParams.PRIVATE_FLAG_UNRESTRICTED_GESTURE_EXCLUSION
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    updateTouchable(false)
                }

        override fun attach() {
            manager.addView(view, params)
            added = true
        }

        override fun setTouchable(touchable: Boolean) {
            params.updateTouchable(touchable)
            manager.updateViewLayout(view, params)
        }

        override fun detach() {
            if (added) manager.removeViewImmediate(view)
            added = false
        }
    }

    private inner class TaskCanvasHost(
        private val view: View,
        private val windowContext: Context,
        private val display: Display,
    ) : CanvasHost, TaskOverlayController.Callback {
        private var viewHost: SurfaceControlViewHost? = null
        private var surfacePackage: SurfaceControlViewHost.SurfacePackage? = null
        private var attachment: AutoCloseable? = null
        private var params: WindowManager.LayoutParams? = null

        override fun attach() {
            val controller =
                checkNotNull((appContext as? HasWMComponent)?.getWMComponent())
                    .getTaskOverlayController()
            val bounds =
                checkNotNull(controller.getTaskInfo(taskId))
                    .configuration
                    .windowConfiguration
                    .bounds
            val layoutParams =
                overlayParams(bounds.width(), bounds.height(), CANVAS_TITLE).apply {
                    updateTouchable(false)
                }
            params = layoutParams
            val host =
                SurfaceControlViewHost(
                    windowContext,
                    display,
                    null as InputTransferToken?,
                    "ScreenRecordMarkup",
                )
            viewHost = host
            host.setView(view, layoutParams)
            val hostPackage = checkNotNull(host.surfacePackage)
            surfacePackage = hostPackage
            attachment =
                controller.attach(
                    taskId,
                    SurfaceControl(hostPackage.surfaceControl, "ScreenRecordMarkup"),
                    context.mainExecutor,
                    this,
                )
        }

        override fun setTouchable(touchable: Boolean) {
            val layoutParams = params ?: return
            layoutParams.updateTouchable(touchable)
            viewHost?.relayout(layoutParams)
        }

        override fun detach() {
            attachment?.close()
            attachment = null
            surfacePackage?.release()
            surfacePackage = null
            viewHost?.release()
            viewHost = null
            params = null
        }

        override fun onTaskInfoChanged(taskInfo: RunningTaskInfo) {
            val layoutParams = params ?: return
            if (!taskInfo.isVisible && state.tool != MarkupTool.NONE) selectTool(MarkupTool.NONE)
            val bounds = taskInfo.configuration.windowConfiguration.bounds
            if (layoutParams.width == bounds.width() && layoutParams.height == bounds.height()) {
                return
            }
            layoutParams.width = bounds.width()
            layoutParams.height = bounds.height()
            viewHost?.relayout(layoutParams)
        }

        override fun onTaskVanished() {
            hide()
        }
    }

    private inner class Panel(context: Context) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0

        init {
            addView(
                ComposeView(context).apply {
                    setContent {
                        PlatformTheme {
                            ScreenRecordMarkupToolbar(state, this@ScreenRecordMarkupOverlay)
                        }
                    }
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT),
            )
        }

        fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            ComposeInitializer.onAttachedToWindow(this)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            ComposeInitializer.onDetachedFromWindow(this)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> rememberStart(event)
                MotionEvent.ACTION_MOVE ->
                    if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) {
                        performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                        rememberStart(event)
                        return true
                    }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                panelParams?.let {
                    it.x = startX + (event.rawX - downX).roundToInt()
                    it.y = startY + (event.rawY - downY).roundToInt()
                    updatePanelPosition()
                }
            }
            return true
        }

        private fun rememberStart(event: MotionEvent) {
            downX = event.rawX
            downY = event.rawY
            startX = panelParams?.x ?: 0
            startY = panelParams?.y ?: 0
        }
    }

    private companion object {
        const val TAG = "ScreenRecordMarkup"
        const val CANVAS_TITLE = "Screen recording markup canvas"
        const val PANEL_WIDTH_DP = 316
        const val PANEL_BOTTOM_OFFSET_DP = 176
    }
}
