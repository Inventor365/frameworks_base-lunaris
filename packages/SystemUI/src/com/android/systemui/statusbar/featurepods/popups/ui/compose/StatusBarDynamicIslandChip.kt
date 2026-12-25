/*
 * Copyright (C) 2026 The Android Open Source Project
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

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal val DynamicIslandCompanionDiameter = 34.dp
internal val DynamicIslandCompanionGap = 8.dp

internal data class DynamicIslandCollapseState(
    val widthFraction: Float,
    val heightFraction: Float,
    val contentAlpha: Float,
    val contentScale: Float,
    val surfaceAlpha: Float,
    val restDiameterPx: Float?,
    val pulseScale: Float,
) {
    fun compactBounds(size: Size): Rect {
        val rest = (restDiameterPx ?: (size.height * 0.45f)).coerceAtMost(size.minDimension)
        val width = (rest + (size.width - rest) * widthFraction).coerceIn(0f, size.width)
        val height = (rest + (size.height - rest) * heightFraction).coerceIn(0f, size.height)
        return Rect(
            Offset((size.width - width) / 2f, (size.height - height) / 2f),
            Size(width, height),
        )
    }
}

internal fun Modifier.islandCompactMorph(
    state: DynamicIslandCollapseState,
    outline: Color,
    drawBackground: Boolean = true,
): Modifier =
    graphicsLayer {
            scaleX = state.pulseScale
            scaleY = state.pulseScale
        }
        .drawWithContent {
            val rest =
                (state.restDiameterPx ?: (size.height * 0.45f)).coerceAtMost(
                    minOf(size.width, size.height)
                )
            val width = (rest + (size.width - rest) * state.widthFraction).coerceAtLeast(0f)
            val height = (rest + (size.height - rest) * state.heightFraction).coerceAtLeast(0f)
            val left = (size.width - width) / 2f
            val top = (size.height - height) / 2f
            val radius = minOf(width, height) / 2f
            if (drawBackground) {
                drawRoundRect(
                    Color.Black,
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = CornerRadius(radius),
                    alpha = state.surfaceAlpha,
                )
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    outline,
                    topLeft = Offset(left + stroke / 2f, top + stroke / 2f),
                    size =
                        Size(
                            (width - stroke).coerceAtLeast(0f),
                            (height - stroke).coerceAtLeast(0f),
                        ),
                    cornerRadius = CornerRadius((radius - stroke / 2f).coerceAtLeast(0f)),
                    alpha = state.surfaceAlpha,
                    style = Stroke(stroke),
                )
            }
            val path =
                Path().apply {
                    addRoundRect(
                        RoundRect(left, top, left + width, top + height, CornerRadius(radius))
                    )
                }
            clipPath(path) { this@drawWithContent.drawContent() }
        }

@Composable
internal fun rememberDynamicIslandCollapseState(
    isOpen: Boolean,
    popupAttached: Boolean,
): DynamicIslandCollapseState {
    val initialSize = if (isOpen) 0f else 1f
    val width = remember { IslandMotionSpring(initialSize) }
    val height = remember { IslandMotionSpring(initialSize) }
    val contentAlpha = remember { Animatable(initialSize) }
    val contentScale = remember { Animatable(if (isOpen) 0.9f else 1f) }
    val surfaceAlpha = remember { Animatable(initialSize) }
    val fadeDelay = remember { Animatable(0f) }
    val pulse = remember { Animatable(0f) }
    var wasAttached by remember { mutableStateOf(popupAttached) }
    val restDiameter = islandRestDiameterPx()

    LaunchedEffect(isOpen) {
        coroutineScope {
            launch {
                width.animateTo(
                    if (isOpen) 0f else 1f,
                    if (isOpen) DynamicIslandMotion.springFor(0.34f, 0.86f)
                    else DynamicIslandMotion.springFor(0.38f, 0.70f),
                )
            }
            launch {
                height.animateTo(
                    if (isOpen) 0f else 1f,
                    if (isOpen) DynamicIslandMotion.springFor(0.34f, 0.86f)
                    else DynamicIslandMotion.springFor(0.34f, 0.75f),
                )
            }
        }
    }

    LaunchedEffect(isOpen) {
        coroutineScope {
            launch {
                if (isOpen) {
                    fadeDelay.snapTo(0f)
                    fadeDelay.animateTo(1f, tween(260, easing = LinearEasing))
                    surfaceAlpha.animateTo(0f, DynamicIslandMotion.PillFade)
                } else {
                    surfaceAlpha.animateTo(1f, DynamicIslandMotion.springFor(0.10f, 1f))
                }
            }
            launch {
                contentAlpha.animateTo(
                    if (isOpen) 0f else 1f,
                    if (isOpen) tween(110, easing = LinearEasing)
                    else tween(160, easing = DynamicIslandMotion.ContentIn),
                )
            }
            launch {
                contentScale.animateTo(
                    if (isOpen) 0.9f else 1f,
                    if (isOpen) tween(110, easing = LinearEasing)
                    else tween(160, easing = DynamicIslandMotion.ButtonDown),
                )
            }
        }
    }

    LaunchedEffect(popupAttached) {
        val returning = wasAttached && !popupAttached
        wasAttached = popupAttached
        if (returning) {
            pulse.animateTo(
                0f,
                DynamicIslandMotion.springFor(0.30f, 0.55f, 0.0005f),
                initialVelocity = pulse.velocity + 1.4f,
            )
        }
    }

    return DynamicIslandCollapseState(
        width.value,
        height.value,
        contentAlpha.value,
        contentScale.value,
        surfaceAlpha.value,
        restDiameter,
        1f + pulse.value,
    )
}
