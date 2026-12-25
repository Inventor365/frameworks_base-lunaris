/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.lmofreeform

import android.annotation.SuppressLint
import android.graphics.PixelFormat
import android.util.Slog
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import com.android.wm.shell.common.DisplayLayout
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility")
class LmoFreeformMinimizedIcon(
    private val controller: LmoFreeformController,
    private val window: LmoFreeformWindow,
) {

    private val context = controller.context
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val params = WindowManager.LayoutParams()
    private var view: View? = null
    private var displayHeight = 0

    fun show(): Boolean {
        val res = controller.resources
        val icon = res.inflate(MINIMIZED_LAYOUT) ?: return false
        val width = res.dimen("minimized_container_width") ?: return false
        val height = res.dimen("minimized_container_height") ?: return false
        val image = res.child<ImageView>(icon, "minimizedIconImage") ?: return false
        image.setImageDrawable(
            runCatching {
                context.packageManager.getApplicationIcon(window.request.packageName)
            }.getOrNull() ?: context.packageManager.defaultActivityIcon
        )
        icon.visibility = View.VISIBLE
        icon.setOnClickListener { window.restore() }
        icon.setOnTouchListener(DragListener())

        displayHeight = controller.displayLayout()?.height() ?: 0
        params.apply {
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            this.width = width
            this.height = height
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            privateFlags = privateFlags or
                    WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY
            format = PixelFormat.TRANSLUCENT
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            x = -icon.paddingRight
            y = clamp(window.minimizedY ?: (-displayHeight * 0.35f).roundToInt())
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = android.R.style.Animation_Toast
            title = "LmoFreeformMinimized"
        }
        return try {
            windowManager.addView(icon, params)
            view = icon
            true
        } catch (e: RuntimeException) {
            Slog.e(LmoFreeformController.TAG, "Could not show the minimized window", e)
            false
        }
    }

    fun remove() {
        val icon = view ?: return
        view = null
        try {
            windowManager.removeViewImmediate(icon)
        } catch (e: RuntimeException) {
            Slog.w(LmoFreeformController.TAG, "Could not remove the minimized window", e)
        }
    }

    fun onDisplayChanged(layout: DisplayLayout) {
        displayHeight = layout.height()
        moveTo(params.y)
    }

    private fun moveTo(y: Int) {
        val icon = view ?: return
        params.y = clamp(y)
        window.minimizedY = params.y
        try {
            windowManager.updateViewLayout(icon, params)
        } catch (e: RuntimeException) {
            Slog.w(LmoFreeformController.TAG, "Could not move the minimized window", e)
        }
    }

    private fun clamp(y: Int): Int {
        val maxY = ((displayHeight - params.height) / 2).coerceAtLeast(0)
        return y.coerceIn(-maxY, maxY)
    }

    private inner class DragListener : View.OnTouchListener {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f
        private var startWindowY = 0
        private var dragging = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    startWindowY = params.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaY = event.rawY - startY
                    if (dragging || abs(deltaY) > touchSlop) {
                        dragging = true
                        moveTo(startWindowY + deltaY.roundToInt())
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val deltaY = event.rawY - startY
                    if (dragging) {
                        moveTo(startWindowY + deltaY.roundToInt())
                    } else if (hypot(event.rawX - startX, deltaY) <= touchSlop) {
                        v.performClick()
                    }
                }
            }
            return true
        }
    }

    private companion object {
        const val MINIMIZED_LAYOUT = "view_freeform_minimized"
    }
}
