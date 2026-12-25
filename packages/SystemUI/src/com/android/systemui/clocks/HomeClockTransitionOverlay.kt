/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.clocks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.SurfaceControl
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import com.android.systemui.res.R

internal data class HomeClockPicture(val bitmap: Bitmap, val content: RectF)

internal data class HomeClockViewport(
    val uid: Int,
    val displayId: Int,
    val width: Int,
    val height: Int,
    val x: Int,
    val y: Int,
)

internal class HomeClockTransitionOverlay(
    context: Context,
    display: Display,
    initialViewport: HomeClockViewport,
) : FrameLayout(ContextThemeWrapper(
    context.createWindowContext(display, WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG, null),
    context.applicationInfo.theme,
)) {
    val displayId = display.displayId
    val uid = initialViewport.uid
    val clock: ClockStyle = (LayoutInflater.from(this.context)
        .inflate(R.layout.keyguard_clock_style, this, false) as ClockStyle).apply {
        isHomeScreenClock = true
        alpha = 0f
    }
    private val holder = FrameLayout(this.context).apply {
        clipChildren = false
        clipToPadding = false
    }
    private var viewport = initialViewport
    private var picture: HomeClockPicture? = null
    private var sourceBounds: (() -> RectF?)? = null
    private var onPrepare: ((HomeClockTransitionOverlay, RectF, Runnable) -> Boolean)? = null
    private var onFrame: (() -> Unit)? = null
    private var onReady: ((HomeClockTransitionOverlay, RectF) -> Unit)? = null

    val bounds = RectF()
    var pictureAlpha = 0f
    var clockPadding = 0f
    var useAdditiveBlend = false
    var ready = false
        private set
    var destroyed = false
        private set
    private val manager = requireNotNull(this.context.getSystemService(WindowManager::class.java))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val blendPaint = Paint().apply { blendMode = BlendMode.PLUS }
    private val imageMatrix = Matrix()
    private val localBounds = RectF()
    private val blendBounds = RectF()
    private val position = IntArray(2)
    private var active = false
    private var readyScheduled = false
    private var preDrawRegistered = false
    private var added = false
    private var surfaceHiddenByTransaction = false

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        if (active && !destroyed) {
            if (!readyScheduled) {
                sourceBounds?.invoke()?.let(bounds::set)
                val start = RectF(bounds)
                readyScheduled = true
                val committed = Runnable {
                    if (active && !destroyed) {
                        ready = true
                        onReady?.invoke(this, start)
                    }
                }
                val prepared = onPrepare?.invoke(this, start, committed) == true
                if (!prepared) {
                    if (isHardwareAccelerated) viewTreeObserver.registerFrameCommitCallback(committed)
                    else post(committed)
                }
            }
            onFrame?.invoke()
        }
        true
    }

    init {
        setWillNotDraw(true)
        clipChildren = false
        clipToPadding = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        visibility = View.GONE
        holder.addView(clock, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = clockTopMargin(initialViewport.y)
        })
        addView(holder, LayoutParams(initialViewport.width, initialViewport.height).apply {
            leftMargin = initialViewport.x
            topMargin = initialViewport.y
        })
        addWindow()
    }

    private fun clockTopMargin(viewportY: Int): Int =
        (resources.getDimensionPixelSize(R.dimen.status_bar_height) * 1.25f).toInt() - viewportY

    private fun addWindow() {
        if (added || destroyed) return
        manager.addView(this, WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = "HomeClockTransition"
            accessibilityTitle = " "
            gravity = Gravity.TOP or Gravity.LEFT
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            privateFlags = WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY or
                WindowManager.LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION
            windowAnimations = 0
        })
        added = true
    }

    fun updateViewport(next: HomeClockViewport) {
        if (destroyed) return
        val changed = viewport != next
        viewport = next
        (clock.layoutParams as? LayoutParams)?.let { params ->
            val top = clockTopMargin(next.y)
            if (params.topMargin != top) {
                params.topMargin = top
                clock.layoutParams = params
            }
        }
        if (!changed) return
        (holder.layoutParams as? LayoutParams)?.let { params ->
            if (params.width != next.width || params.height != next.height ||
                params.leftMargin != next.x || params.topMargin != next.y) {
                params.width = next.width
                params.height = next.height
                params.leftMargin = next.x
                params.topMargin = next.y
                holder.layoutParams = params
            }
        }
    }

    fun activate(
        nextPicture: HomeClockPicture?,
        initialBounds: RectF,
        nextViewport: HomeClockViewport,
        sourceBoundsProvider: () -> RectF?,
        prepareCallback: (HomeClockTransitionOverlay, RectF, Runnable) -> Boolean,
        frameCallback: () -> Unit,
        readyCallback: (HomeClockTransitionOverlay, RectF) -> Unit,
    ) {
        if (destroyed) return
        if (!added) addWindow()
        updateViewport(nextViewport)
        clock.resetHomeClockTransition()
        clock.setGlassTransitionAmount(1f)
        clock.animationMatrix = null
        clock.alpha = 0f
        picture = nextPicture
        bounds.set(initialBounds)
        pictureAlpha = if (nextPicture != null) 1f else 0f
        clockPadding = 0f
        useAdditiveBlend = nextPicture != null
        sourceBounds = sourceBoundsProvider
        onPrepare = prepareCallback
        onFrame = frameCallback
        onReady = readyCallback
        ready = false
        readyScheduled = false
        active = true
        setWillNotDraw(nextPicture == null)
        alpha = 1f
        if (surfaceHiddenByTransaction) {
            viewRootImpl?.surfaceControl?.takeIf { it.isValid }?.let { sc ->
                runCatching { SurfaceControl.Transaction().use { it.show(sc).apply() } }
            }
            surfaceHiddenByTransaction = false
        }
        if (!preDrawRegistered) {
            viewTreeObserver.addOnPreDrawListener(preDraw)
            preDrawRegistered = true
        }
        visibility = View.VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bitmapPicture = picture ?: return
        if (!active || destroyed || pictureAlpha <= 0f) return
        getLocationOnScreen(position)
        localBounds.set(bounds)
        localBounds.offset(-position[0].toFloat(), -position[1].toFloat())
        imageMatrix.setRectToRect(bitmapPicture.content, localBounds, Matrix.ScaleToFit.FILL)
        if (useAdditiveBlend && pictureAlpha < 1f) {
            blendBounds.set(
                0f, 0f, bitmapPicture.bitmap.width.toFloat(), bitmapPicture.bitmap.height.toFloat(),
            )
            imageMatrix.mapRect(blendBounds)
            localBounds.inset(-clockPadding, -clockPadding)
            blendBounds.union(localBounds)
        }
        paint.alpha = (pictureAlpha.coerceIn(0f, 1f) * 255).toInt()
        canvas.drawBitmap(bitmapPicture.bitmap, imageMatrix, paint)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (picture != null && useAdditiveBlend && pictureAlpha > 0f && pictureAlpha < 1f) {
            val layer = canvas.saveLayer(blendBounds, blendPaint)
            super.dispatchDraw(canvas)
            canvas.restoreToCount(layer)
        } else {
            super.dispatchDraw(canvas)
        }
    }

    fun hideOnDraw(view: View, committed: Runnable): Boolean {
        if (!view.isHardwareAccelerated) return false
        val root = view.rootSurfaceControl ?: return false
        val surface = viewRootImpl?.surfaceControl?.takeIf { it.isValid } ?: return false
        return runCatching {
            val applied = SurfaceControl.Transaction().use {
                it.hide(surface).addTransactionCommittedListener(context.mainExecutor) {
                    committed.run()
                }
                root.applyTransactionOnDraw(it)
            }
            if (applied) surfaceHiddenByTransaction = true
            applied
        }.getOrDefault(false)
    }

    fun deactivate() {
        if (!active && visibility == View.GONE) return
        active = false
        ready = false
        readyScheduled = false
        if (preDrawRegistered) {
            viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
            preDrawRegistered = false
        }
        sourceBounds = null
        onPrepare = null
        onFrame = null
        onReady = null
        picture = null
        pictureAlpha = 0f
        useAdditiveBlend = false
        setWillNotDraw(true)
        clock.resetHomeClockTransition()
        clock.setGlassTransitionAmount(1f)
        clock.animationMatrix = null
        clock.alpha = 0f
        visibility = View.GONE
    }

    fun destroy() {
        if (destroyed) return
        deactivate()
        destroyed = true
        if (added) runCatching { manager.removeViewImmediate(this) }
        added = false
    }
}
