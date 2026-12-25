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

package com.android.systemui.volume.dialog.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.android.axion.blur.AxBlurBackgroundRenderer
import com.android.systemui.res.R

/**
 * A drop-in replacement for the plain background [View] in the Redesigned volume dialog.
 * Applies real-time AxBlur backdrop blur over the rounded-rect panel, falling back to the
 * original drawable when blur is unavailable or disabled.
 */
class VolumeDialogBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val blurRenderer = AxBlurBackgroundRenderer(this)
    private val ringerRect = Rect()
    private val fullCornerRadius =
        resources.getDimensionPixelSize(R.dimen.volume_dialog_background_corner_radius).toFloat()
    private val fullCornerRadii = FloatArray(8) { fullCornerRadius }

    private var ringerBackgroundView: View? = null
    private var baseLeft = 0
    private var baseTop = 0
    private var hasBaseBounds = false
    private var isSyncingBounds = false
    private var preDrawRegistered = false
    private var lastRadiusDrawable: GradientDrawable? = null
    private var lastRadiusAppliedFull = false

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        syncWithRinger()
        true
    }

    fun isBlurActive(): Boolean = blurRenderer.isCrossWindowBlurActive()

    fun setRingerBackgroundView(view: View?) {
        if (ringerBackgroundView === view) return
        ringerBackgroundView?.background?.alpha = 255
        ringerBackgroundView = view
        syncWithRinger()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        blurRenderer.onAttachedToWindow()
        if (!preDrawRegistered) {
            viewTreeObserver.addOnPreDrawListener(preDrawListener)
            preDrawRegistered = true
        }
    }

    override fun onDetachedFromWindow() {
        if (preDrawRegistered) {
            if (viewTreeObserver.isAlive) {
                viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            }
            preDrawRegistered = false
        }
        ringerBackgroundView?.background?.alpha = 255
        blurRenderer.onDetachedFromWindow()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        blurRenderer.onVisibilityAggregated(isVisible)
        if (isVisible) {
            syncWithRinger()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (!isSyncingBounds) {
            baseLeft = left
            baseTop = top
            hasBaseBounds = true
            syncWithRinger()
        }
    }

    override fun draw(canvas: Canvas) {
        if (!isDrawingWithoutBackground && blurRenderer.isTintOverrideEnabled() &&
            blurRenderer.drawBackground(canvas, background)
        ) {
            drawWithoutBackground(canvas)
        } else {
            super.draw(canvas)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!isDrawingWithoutBackground && !blurRenderer.drawBackground(canvas, background)) {
            super.onDraw(canvas)
        }
    }

    private fun syncWithRinger() {
        val ringer = ringerBackgroundView ?: return
        val parentGroup = parent as? ViewGroup ?: return
        if (!hasBaseBounds) return

        val blurActive = blurRenderer.isCrossWindowBlurActive()
        if (blurActive && ringer.isShown && ringer.width > 0 && ringer.height > 0) {
            val ringerBg = ringer.background
            if (ringerBg != null && ringerBg.alpha != 0) {
                ringerBg.alpha = 0
            }

            val bg = background as? GradientDrawable
            if (bg != null && (bg !== lastRadiusDrawable || !lastRadiusAppliedFull)) {
                bg.cornerRadii = fullCornerRadii
                lastRadiusDrawable = bg
                lastRadiusAppliedFull = true
            }

            ringer.getDrawingRect(ringerRect)
            parentGroup.offsetDescendantRectToMyCoords(ringer, ringerRect)

            val targetLeft = minOf(baseLeft, ringerRect.left)
            val targetTop = minOf(baseTop, ringerRect.top)
            if (targetLeft != left || targetTop != top) {
                isSyncingBounds = true
                try {
                    layout(targetLeft, targetTop, right, bottom)
                } finally {
                    isSyncingBounds = false
                }
            }
        } else {
            lastRadiusAppliedFull = false
            val ringerBg = ringer.background
            if (ringerBg != null && ringerBg.alpha != 255) {
                ringerBg.alpha = 255
            }
            if (baseLeft != left || baseTop != top) {
                isSyncingBounds = true
                try {
                    layout(baseLeft, baseTop, right, bottom)
                } finally {
                    isSyncingBounds = false
                }
            }
        }
    }
}
