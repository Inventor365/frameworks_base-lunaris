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

package com.android.systemui.statusbar.featurepods.popups.ui.compose

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.android.axion.blur.AxBlurBackgroundRenderer
import com.android.axion.blur.LocalAxBlurEnabled
import kotlin.math.roundToInt

internal class PopupBlurHost(context: Context) : View(context) {
    private val blur = AxBlurBackgroundRenderer(this)
    private val bounds = RectF()
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var hasAppearance = false
    private var shape: Shape? = null
    private var shapeDensity = Density(context.resources.displayMetrics.density)
    private var shapeLayoutDirection = LayoutDirection.Ltr
    private var outlineResolved = false
    private var clipPath: AndroidPath? = null
    private var cornerRadiusPx = 0f
    private var uniformRoundedRect = false
    private var overlayColor = 0
    private var fallbackColor = 0
    private var blurEnabled = false
    private var blurAlpha = 255

    fun updateAppearance(
        shape: Shape,
        density: Density,
        layoutDirection: LayoutDirection,
        overlayColor: Int,
        fallbackColor: Int,
        enabled: Boolean,
        blurAlpha: Int,
    ) {
        val shapeChanged =
            this.shape != shape ||
                shapeDensity != density ||
                shapeLayoutDirection != layoutDirection
        if (
            hasAppearance &&
                !shapeChanged &&
                this.overlayColor == overlayColor &&
                this.fallbackColor == fallbackColor &&
                this.blurEnabled == enabled &&
                this.blurAlpha == blurAlpha
        ) {
            return
        }
        hasAppearance = true
        if (shapeChanged) {
            this.shape = shape
            shapeDensity = density
            shapeLayoutDirection = layoutDirection
            outlineResolved = false
            clipPath = null
        }
        this.overlayColor = overlayColor
        this.fallbackColor = fallbackColor
        this.blurEnabled = enabled
        this.blurAlpha = blurAlpha
        fallbackPaint.color = fallbackColor
        blur.setSurfaceAlpha(blurAlpha)
        blur.setEnabled(enabled)
        if (!enabled || blurAlpha <= 0) {
            blur.clear()
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bounds.set(0f, 0f, w.toFloat(), h.toFloat())
        outlineResolved = false
        clipPath = null
        if (w <= 0 || h <= 0) blur.clear()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        blur.onAttachedToWindow()
        (parent as? ViewGroup)?.layoutTransition = null
    }

    override fun onDetachedFromWindow() {
        blur.onDetachedFromWindow()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        blur.onVisibilityAggregated(isVisible)
    }

    override fun verifyDrawable(who: Drawable): Boolean =
        blur.verifyDrawable(who) || super.verifyDrawable(who)

    override fun draw(canvas: Canvas) {
        if (width <= 0 || height <= 0 || blurAlpha <= 0) return
        val currentShape = shape ?: return
        if (!outlineResolved) {
            val outline =
                currentShape.createOutline(
                    Size(width.toFloat(), height.toFloat()),
                    shapeLayoutDirection,
                    shapeDensity,
                )
            uniformRoundedRect =
                when (outline) {
                    is Outline.Rectangle ->
                        outline.rect.left == 0f &&
                            outline.rect.top == 0f &&
                            outline.rect.right == width.toFloat() &&
                            outline.rect.bottom == height.toFloat()
                    is Outline.Rounded -> {
                        val r = outline.roundRect
                        r.left == 0f &&
                            r.top == 0f &&
                            r.right == width.toFloat() &&
                            r.bottom == height.toFloat() &&
                            r.topLeftCornerRadius.x == r.topLeftCornerRadius.y &&
                            r.topLeftCornerRadius == r.topRightCornerRadius &&
                            r.topLeftCornerRadius == r.bottomRightCornerRadius &&
                            r.topLeftCornerRadius == r.bottomLeftCornerRadius
                    }
                    is Outline.Generic -> false
                }
            cornerRadiusPx =
                when (outline) {
                    is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
                    is Outline.Generic ->
                        if (currentShape is LunarisBarSquircle)
                            minOf(
                                with(shapeDensity) { currentShape.radius.toPx() },
                                width / 2f,
                                height / 2f,
                            )
                        else 0f
                    is Outline.Rectangle -> 0f
                }
            clipPath =
                if (uniformRoundedRect) {
                    null
                } else {
                    Path()
                        .apply {
                            when (outline) {
                                is Outline.Generic -> addPath(outline.path)
                                is Outline.Rounded -> addRoundRect(outline.roundRect)
                                is Outline.Rectangle -> addRect(outline.rect)
                            }
                        }
                        .asAndroidPath()
                }
            outlineResolved = true
        }
        if (uniformRoundedRect) {
            if (!blur.draw(canvas, 0, 0, width, height, cornerRadiusPx, overlayColor, blurAlpha)) {
                canvas.drawRoundRect(
                    0f,
                    0f,
                    width.toFloat(),
                    height.toFloat(),
                    cornerRadiusPx,
                    cornerRadiusPx,
                    fallbackPaint,
                )
            }
        } else {
            val path = clipPath ?: return
            if (!blur.draw(canvas, bounds, path, cornerRadiusPx, overlayColor, blurAlpha)) {
                canvas.drawPath(path, fallbackPaint)
            }
        }
    }
}

@Composable
internal fun PopupBlurBackground(
    shape: Shape,
    overlayColor: Int,
    fallbackColor: Int,
    modifier: Modifier = Modifier,
    blurAlpha: Float = 1f,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val enabled = LocalAxBlurEnabled.current
    AndroidView(
        factory = { PopupBlurHost(it) },
        update = { view ->
            view.updateAppearance(
                shape,
                density,
                layoutDirection,
                overlayColor,
                fallbackColor,
                enabled,
                (blurAlpha.coerceIn(0f, 1f) * 255).roundToInt(),
            )
        },
        modifier = modifier.clip(shape),
    )
}

@Composable
internal fun RedesignedMediaPopupBackground(shape: Shape) {
    PopupBlurBackground(
        shape = shape,
        overlayColor = 0x750E0E10,
        fallbackColor = 0xE6141416.toInt(),
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
fun PopupSurface(
    shape: Shape,
    modifier: Modifier = Modifier,
    shadowElevation: Dp = 12.dp,
    animateContentAsUnit: Boolean = true,
    content: @Composable () -> Unit,
) {
    val animatedContent: @Composable () -> Unit = {
        if (animateContentAsUnit && LocalLunarisBarState.current.alternativeAnimation) {
            Box(Modifier.islandPopupRow(0), propagateMinConstraints = true) { content() }
        } else content()
    }
    if (LocalIslandPopupContentOnly.current) {
        CompositionLocalProvider(LocalContentColor provides LocalLunarisBarColors.current.content) {
            Box(modifier, propagateMinConstraints = true) { animatedContent() }
        }
    } else {
        LunarisBarSurface(modifier = modifier, shape = shape) { animatedContent() }
    }
}
