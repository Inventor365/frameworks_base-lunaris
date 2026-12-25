/*
 * Copyright (C) 2026 The PenguinOS Project
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.composefragment

import android.util.Log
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp

@Composable
fun Modifier.cosStatusGlow(
    trigger: Any?,
    cornerRadius: Dp,
    enabled: Boolean,
    visible: Boolean = true,
    color: Color = Color.White,
    alpha: () -> Float = { 1f },
): Modifier {
    val glowHolder = remember { EdgeSweepHolder() }
    val progress = remember { Animatable(1f) }
    val restartAlpha = remember { Animatable(1f) }
    var previousTrigger by remember { mutableStateOf<Any?>(null) }
    var wasVisible by remember { mutableStateOf(false) }

    LaunchedEffect(trigger, enabled, visible) {
        if (!enabled || trigger == null) {
            previousTrigger = null
            wasVisible = false
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (!visible) {
            wasVisible = false
            return@LaunchedEffect
        }
        val becameVisible = !wasVisible
        wasVisible = true
        val newTrigger = previousTrigger != trigger
        if (!newTrigger && !becameVisible && progress.value >= 1f) {
            return@LaunchedEffect
        }
        if ((newTrigger || becameVisible) && progress.value < 1f && alpha() > 0f) {
            restartAlpha.animateTo(0f, tween(100))
        }
        if (newTrigger || becameVisible || alpha() <= 0f) {
            progress.snapTo(0f)
            restartAlpha.snapTo(1f)
        }
        previousTrigger = trigger
        progress.animateTo(
            1f,
            tween(((1f - progress.value) * EdgeSweep.DURATION_MS).toInt(), easing = LinearEasing),
        )
    }

    if (!enabled || trigger == null) return this
    return drawWithContent {
        drawContent()
        val p = progress.value
        val opacity = (alpha() * restartAlpha.value).coerceIn(0f, 1f)
        if (p < 1f && opacity > 0f) {
            val glow = glowHolder.getOrCreate() ?: return@drawWithContent
            drawIntoCanvas {
                val canvas = it.nativeCanvas
                if (canvas.isHardwareAccelerated) {
                    glow.setColor(color.red, color.green, color.blue)
                    glow.setProgress(p, opacity)
                    glow.draw(
                        canvas,
                        size.width.toInt(),
                        size.height.toInt(),
                        minOf(cornerRadius.toPx(), size.minDimension / 2),
                    )
                }
            }
        }
    }
}

private class EdgeSweepHolder {
    private var glow: EdgeSweep? = null
    private var failed = false

    fun getOrCreate(): EdgeSweep? {
        if (failed) return null
        glow?.let { return it }
        val created =
            runCatching { EdgeSweep() }
                .onFailure {
                    failed = true
                    Log.w("CosStatusGlow", "Could not create the edge sweep", it)
                }
                .getOrNull()
        glow = created
        return created
    }
}
