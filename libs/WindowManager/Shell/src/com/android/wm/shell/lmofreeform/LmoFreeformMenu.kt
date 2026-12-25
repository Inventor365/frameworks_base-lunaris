/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.lmofreeform

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.Slog
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.roundToInt

class LmoFreeformMenu(
    private val controller: LmoFreeformController,
    private val onDismissed: () -> Unit,
) {

    class Item(val tag: String, val visible: Boolean, val action: () -> Unit)

    private val context: Context = controller.context
    private val res = controller.resources
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var host: FrameLayout? = null
    private var panel: ViewGroup? = null
    private var dismissing = false

    @SuppressLint("ClickableViewAccessibility")
    fun show(centerX: Int, top: Int, items: List<Item>): Boolean {
        val display = controller.displayLayout() ?: return false
        val panel = res.inflate(MENU_LAYOUT) ?: return false
        for (item in items) {
            val row = res.child<View>(panel, item.tag) ?: return false
            row.visibility = if (item.visible) View.VISIBLE else View.GONE
            row.setOnClickListener {
                if (dismissing) return@setOnClickListener
                dismiss(animate = true)
                item.action()
            }
        }
        val swapVisible = items.any { it.tag == ITEM_SWAP && it.visible }
        res.child<View>(panel, "menuDivider")?.visibility =
            if (swapVisible) View.VISIBLE else View.GONE

        val width = res.dimen("freeform_menu_width") ?: return false
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val margin = (MARGIN_DP * density).roundToInt()
        val maxLeft = (display.width() - width - margin).coerceAtLeast(margin)
        val maxTop = (display.height() - panel.measuredHeight - margin).coerceAtLeast(margin)
        val left = (centerX - width / 2).coerceIn(margin, maxLeft)
        val panelTop = top.coerceIn(margin, maxTop)

        val host = object : FrameLayout(context) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) dismiss(animate = true)
                return true
            }
        }
        host.layoutDirection = View.LAYOUT_DIRECTION_LTR
        host.addView(
            panel,
            FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT
            ).apply {
                leftMargin = left
                topMargin = panelTop
            }
        )
        panel.layoutDirection = context.resources.configuration.layoutDirection
        panel.pivotX = (centerX - left).toFloat()
        panel.pivotY = 0f
        panel.scaleX = START_SCALE
        panel.scaleY = START_SCALE
        panel.alpha = 0f
        val radius = RADIUS_DP * density
        panel.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        panel.background = createBackground(null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            privateFlags = privateFlags or WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            title = "LmoFreeformMenu"
        }
        try {
            windowManager.addView(host, params)
        } catch (e: RuntimeException) {
            Slog.w(LmoFreeformController.TAG, "Could not show window actions", e)
            return false
        }
        this.host = host
        this.panel = panel
        host.post {
            if (this.host !== host || dismissing) return@post
            panel.background = createBackground(createBlur(panel))
            panel.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(SHOW_DURATION_MS)
                .setInterpolator(SHOW_INTERPOLATOR)
                .start()
        }
        return true
    }

    private fun createBlur(panel: View): Drawable? {
        if (!windowManager.isCrossWindowBlurEnabled) return null
        val blur = panel.viewRootImpl?.createBackgroundBlurDrawable() ?: return null
        val color = res.color("color_menu_background") ?: Color.BLACK
        blur.setBlurRadius((BLUR_RADIUS_DP * density).roundToInt())
        blur.setCornerRadius(RADIUS_DP * density)
        blur.setColor(Color.argb(BLUR_TINT_ALPHA, Color.red(color), Color.green(color),
            Color.blue(color)))
        blur.setApplyRenderNodeAlpha(true)
        return blur
    }

    private fun createBackground(blur: Drawable?): Drawable {
        val radius = RADIUS_DP * density
        val outline = GradientDrawable().apply {
            cornerRadius = radius
            setStroke(density.roundToInt().coerceAtLeast(1),
                res.color("color_menu_stroke") ?: Color.TRANSPARENT)
        }
        val fill = blur ?: GradientDrawable().apply {
            cornerRadius = radius
            setColor(res.color("color_menu_background") ?: Color.BLACK)
        }
        return LayerDrawable(arrayOf(fill, outline))
    }

    fun dismiss(animate: Boolean) {
        val host = host ?: return
        if (!animate) {
            remove(host)
            return
        }
        if (dismissing) return
        dismissing = true
        onDismissed()
        panel?.animate()
            ?.alpha(0f)
            ?.scaleX(DISMISS_SCALE)
            ?.scaleY(DISMISS_SCALE)
            ?.setDuration(DISMISS_DURATION_MS)
            ?.setInterpolator(DISMISS_INTERPOLATOR)
            ?.withEndAction { remove(host) }
            ?.start()
    }

    private fun remove(host: View) {
        if (this.host !== host) return
        this.host = null
        panel?.animate()?.cancel()
        panel = null
        if (!dismissing) {
            dismissing = true
            onDismissed()
        }
        try {
            windowManager.removeViewImmediate(host)
        } catch (e: RuntimeException) {
            Slog.w(LmoFreeformController.TAG, "Could not remove window actions", e)
        }
    }

    companion object {
        const val ITEM_FULLSCREEN = "menuFullscreen"
        const val ITEM_SPLIT = "menuSplit"
        const val ITEM_MINIMIZE = "menuMinimize"
        const val ITEM_CLOSE = "menuClose"
        const val ITEM_SWAP = "menuSwap"
        private const val MENU_LAYOUT = "view_freeform_menu"
        private const val MARGIN_DP = 8f
        private const val RADIUS_DP = 24f
        private const val BLUR_RADIUS_DP = 28f
        private const val BLUR_TINT_ALPHA = 0xC7
        private const val START_SCALE = 0.35f
        private const val DISMISS_SCALE = 0.92f
        private const val SHOW_DURATION_MS = 280L
        private const val DISMISS_DURATION_MS = 160L
        private val SHOW_INTERPOLATOR = PathInterpolator(0.25f, 1.12f, 0.45f, 1f)
        private val DISMISS_INTERPOLATOR = PathInterpolator(0.4f, 0f, 1f, 1f)
    }
}
