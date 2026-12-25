/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.topwindoweffects

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.util.RotationUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceControl
import android.view.View
import android.view.ViewRootImpl
import android.view.WindowManager.LayoutParams
import android.view.animation.PathInterpolator
import kotlin.math.roundToInt

class ButtonBezelView(
    context: Context,
    val deviceId: Int,
    private val remove: () -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val profile = Path()
    private val rotationId = resources.configuration.windowConfiguration.displayRotation
        .takeIf { it in Surface.ROTATION_0..Surface.ROTATION_270 } ?: Surface.ROTATION_0
    private var angle = 0f
    private val depth = dp(6)
    private var amount = 0f
    private var held = false
    private var motion: ValueAnimator? = null
    private val timeout = Runnable { release() }
    private val captureExclusion = object : ViewRootImpl.SurfaceChangedCallback {
        override fun surfaceCreated(transaction: SurfaceControl.Transaction) =
            excludeFromCapture(transaction)

        override fun surfaceReplaced(transaction: SurfaceControl.Transaction) =
            excludeFromCapture(transaction)

        override fun surfaceDestroyed() {}
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewRootImpl?.addSurfaceChangedCallback(captureExclusion)
    }

    override fun onDetachedFromWindow() {
        viewRootImpl?.removeSurfaceChangedCallback(captureExclusion)
        super.onDetachedFromWindow()
    }

    private fun excludeFromCapture(transaction: SurfaceControl.Transaction) {
        val surface = viewRootImpl?.surfaceControl ?: return
        if (surface.isValid) transaction.setSkipScreenshot(surface, true)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    fun layoutFor(key: Int, left: Boolean, bias: Float, gapDp: Int): LayoutParams {
        val bounds = resources.configuration.windowConfiguration.maxBounds
        val sideways = rotationId == Surface.ROTATION_90 || rotationId == Surface.ROTATION_270
        val w = if (sideways) bounds.height() else bounds.width()
        val h = if (sideways) bounds.width() else bounds.height()
        val power = key == KeyEvent.KEYCODE_POWER
        val length = dp(if (power) 84 else 62)
        val inset = length / 2f + dp(12)
        val spread = if (power) 0f else (length + dp(gapDp)) / 2f
        val reach = spread + length / 2f
        val center = (inset + bias * (h - 2 * inset)).coerceAtMost(h - reach).coerceAtLeast(reach)
        val offset = if (key == KeyEvent.KEYCODE_VOLUME_UP) -spread else spread
        val top = (center + offset - length / 2f).roundToInt()
            .coerceIn(0, (h - length).coerceAtLeast(0))
        val start = if (left) 0 else w - depth
        val frame = Rect(start, top, start + depth, top + length)
        RotationUtils.rotateBounds(frame, w, h, rotationId)

        val half = length / 2f
        val d = depth.toFloat()
        profile.moveTo(0f, -half)
        profile.cubicTo(0f, -half * .65f, d, -half * .75f, d, -half * .4f)
        profile.lineTo(d, half * .4f)
        profile.cubicTo(d, half * .75f, 0f, half * .65f, 0f, half)
        profile.close()
        profile.offset(-d / 2f, 0f)
        angle = (if (left) 0f else 180f) - 90f * rotationId

        return LayoutParams(
            frame.width(), frame.height(), LayoutParams.TYPE_DISPLAY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = "Button bezel"
            gravity = Gravity.TOP or Gravity.LEFT
            x = frame.left
            y = frame.top
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setTrustedOverlay()
        }
    }

    fun press() {
        held = true
        removeCallbacks(timeout)
        postDelayed(timeout, 10_000L)
        animateTo(1f)
    }

    fun release() {
        held = false
        if (motion == null) animateTo(0f)
    }

    fun dismiss() {
        removeCallbacks(timeout)
        cancelMotion()
        remove()
    }

    private fun cancelMotion() {
        val previous = motion
        motion = null
        previous?.cancel()
    }

    private fun animateTo(target: Float) {
        cancelMotion()
        val animator = ValueAnimator.ofFloat(amount, target)
        motion = animator
        animator.duration = if (target == 1f) 95L else 175L
        animator.interpolator = EASE_OUT
        animator.addUpdateListener {
            amount = it.animatedValue as Float
            invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (motion !== animation) return
                motion = null
                if (target == 0f) dismiss() else if (!held) animateTo(0f)
            }
        })
        animator.start()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(width / 2f, height / 2f)
        canvas.rotate(angle)
        canvas.scale(amount, 1f, -depth / 2f, 0f)
        canvas.drawPath(profile, paint)
    }

    private companion object {
        val EASE_OUT = PathInterpolator(.2f, 0f, .15f, 1f)
    }
}
