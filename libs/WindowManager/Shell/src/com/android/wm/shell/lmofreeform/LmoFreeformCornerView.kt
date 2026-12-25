/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.lmofreeform

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

class LmoFreeformCornerView(context: Context, private val isLeft: Boolean) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    var ring = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val corner = lerp(LmoFreeformDecor.CORNER_RADIUS_DP, LmoFreeformDecor.MINI_RADIUS_DP)
        val radius = (corner + lerp(NORMAL_GAP_DP, LmoFreeformDecor.MINI_RING_DP)) * density
        val inner = (SIZE_DP - OUTSET_DP - corner) * density
        val centerX = if (isLeft) width - inner else inner
        val sweep = lerp(NORMAL_SWEEP, MINI_SWEEP)
        val middle = if (isLeft) 135f else 45f
        paint.strokeWidth = lerp(NORMAL_STROKE_DP, MINI_STROKE_DP) * density
        canvas.drawArc(
            centerX - radius, inner - radius, centerX + radius, inner + radius,
            middle - sweep / 2f, sweep, false, paint
        )
    }

    private fun lerp(normal: Float, mini: Float): Float = normal + (mini - normal) * ring

    companion object {
        const val SIZE_DP = 36f
        const val OUTSET_DP = 16f
        private const val NORMAL_GAP_DP = 4f
        private const val NORMAL_STROKE_DP = 3.5f
        private const val MINI_STROKE_DP = 5f
        private const val NORMAL_SWEEP = 58f
        private const val MINI_SWEEP = 82f
    }
}
