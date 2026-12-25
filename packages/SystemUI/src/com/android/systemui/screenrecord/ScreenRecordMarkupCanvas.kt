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

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class ScreenRecordMarkupCanvas(
    context: Context,
    private val state: ScreenRecordMarkupState,
    private val onMarksChanged: () -> Unit,
) : View(context) {
    private class Stroke(val path: Path, val paint: Paint) {
        val erases: Boolean
            get() = paint.xfermode != null
    }

    private val density = resources.displayMetrics.density
    private val smoother = StrokeSmoother(density)
    private val strokes = mutableListOf<Stroke>()
    private val tip = Path()
    private var current: Stroke? = null
    private var committed: Bitmap? = null
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var rawX = 0f
    private var rawY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var endX = 0f
    private var endY = 0f

    val isEmpty: Boolean
        get() = strokes.isEmpty() && current == null

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun undo() {
        discardCurrent()
        if (strokes.removeLastOrNull() == null) return
        if (strokes.all { it.erases }) strokes.clear()
        rebuild()
    }

    fun clear() {
        discardCurrent()
        strokes.clear()
        rebuild()
    }

    fun finishStroke() {
        val stroke = current ?: return
        stroke.path.quadTo(lastX, lastY, rawX + TAP_OFFSET, rawY)
        discardCurrent()
        if (stroke.erases && strokes.isEmpty()) {
            invalidate()
            return
        }
        strokes.add(stroke)
        val bitmap = committed ?: createBitmap()
        bitmap?.let { Canvas(it).drawPath(stroke.path, stroke.paint) }
        committed = bitmap
        invalidate()
        onMarksChanged()
    }

    fun updateGestureExclusion() {
        systemGestureExclusionRects =
            if (state.tool == MarkupTool.NONE) emptyList() else listOf(Rect(0, 0, width, height))
    }

    private fun discardCurrent() {
        current = null
        pointerId = MotionEvent.INVALID_POINTER_ID
    }

    private fun createBitmap(): Bitmap? =
        if (width > 0 && height > 0) {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } else null

    private fun rebuild() {
        if (strokes.isEmpty()) {
            committed = null
        } else {
            committed?.let { bitmap ->
                bitmap.eraseColor(Color.TRANSPARENT)
                val canvas = Canvas(bitmap)
                strokes.forEach { canvas.drawPath(it.path, it.paint) }
            }
        }
        invalidate()
        onMarksChanged()
    }

    private fun newPaint() =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            if (state.tool == MarkupTool.ERASER) {
                strokeWidth = ERASER_WIDTH_DP * density
                xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            } else {
                strokeWidth = PEN_WIDTH_DP * density
                color = state.color
            }
        }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        post {
            if (oldW > 0 && oldH > 0) clear()
            updateGestureExclusion()
        }
    }

    override fun onDraw(canvas: Canvas) {
        committed?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        current?.let {
            canvas.drawPath(it.path, it.paint)
            tip.rewind()
            tip.moveTo(endX, endY)
            tip.quadTo(lastX, lastY, rawX + TAP_OFFSET, rawY)
            canvas.drawPath(tip, it.paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (state.tool == MarkupTool.NONE) return false
                requestUnbufferedDispatch(event)
                startStroke(event)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointerId)
                if (index < 0 || current == null) return true
                for (i in 0 until event.historySize) {
                    extendStroke(
                        event.getHistoricalX(index, i),
                        event.getHistoricalY(index, i),
                        event.getHistoricalEventTime(i),
                    )
                }
                extendStroke(event.getX(index), event.getY(index), event.eventTime)
            }
            MotionEvent.ACTION_POINTER_UP ->
                if (event.getPointerId(event.actionIndex) == pointerId) finishStroke()
            MotionEvent.ACTION_UP -> finishStroke()
            MotionEvent.ACTION_CANCEL -> discardCurrent()
        }
        invalidate()
        return true
    }

    private fun startStroke(event: MotionEvent) {
        pointerId = event.getPointerId(0)
        rawX = event.x
        rawY = event.y
        lastX = rawX
        lastY = rawY
        endX = rawX
        endY = rawY
        smoother.reset(rawX, rawY, event.eventTime)
        current = Stroke(Path().apply { moveTo(rawX, rawY) }, newPaint())
    }

    private fun extendStroke(x: Float, y: Float, time: Long) {
        val path = current?.path ?: return
        rawX = x
        rawY = y
        smoother.add(x, y, time)
        if (hypot(smoother.x - lastX, smoother.y - lastY) < MIN_SEGMENT_DP * density) return
        endX = (lastX + smoother.x) / 2
        endY = (lastY + smoother.y) / 2
        path.quadTo(lastX, lastY, endX, endY)
        lastX = smoother.x
        lastY = smoother.y
    }

    private class StrokeSmoother(private val density: Float) {
        var x = 0f
            private set

        var y = 0f
            private set

        private var previousX = 0f
        private var previousY = 0f
        private var previousTime = 0L
        private var speed = 0f

        fun reset(startX: Float, startY: Float, time: Long) {
            x = startX
            y = startY
            previousX = startX
            previousY = startY
            previousTime = time
            speed = 0f
        }

        fun add(rawX: Float, rawY: Float, time: Long) {
            val seconds = (time - previousTime).coerceAtLeast(1L) / 1000f
            val rawSpeed = hypot(rawX - previousX, rawY - previousY) / density / seconds
            speed += (rawSpeed - speed) * blend(SPEED_CUTOFF_HZ, seconds)
            val amount = blend(MIN_CUTOFF_HZ + speed * CUTOFF_PER_SPEED, seconds)
            x += (rawX - x) * amount
            y += (rawY - y) * amount
            previousX = rawX
            previousY = rawY
            previousTime = time
        }

        private fun blend(cutoff: Float, seconds: Float): Float {
            val step = 2f * PI.toFloat() * cutoff * seconds
            return step / (step + 1f)
        }
    }

    private companion object {
        const val PEN_WIDTH_DP = 5f
        const val ERASER_WIDTH_DP = 28f
        const val MIN_SEGMENT_DP = 1.5f
        const val TAP_OFFSET = 0.1f
        const val SPEED_CUTOFF_HZ = 8f
        const val MIN_CUTOFF_HZ = 3f
        const val CUTOFF_PER_SPEED = 0.03f
    }
}
