/*
 * Copyright (C) 2026 Lunaris AOSP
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

package com.android.systemui.axdynamicbar.ui.compose

import android.app.ActivityManager
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val COMMIT_PROGRESS = 0.26f
private const val COMMIT_VELOCITY = 1.6f
private const val DRAG_RANGE = 0.85f
private const val LEAVE_MILLIS = 110
private const val CONTENT_FADE = 1.3f
private const val BLUR_LEVELS = 3
private const val ARC_SWEEP = 36f
private val ArcColor = Color.White.copy(alpha = 0.42f)

@Stable
internal class KeyguardPillPager(
    private val scope: CoroutineScope,
    private val effects: List<RenderEffect>,
) {
    var progress by mutableFloatStateOf(0f)
        private set

    private var job: Job? = null

    fun drag(offset: Float, width: Float) {
        job?.cancel()
        progress = (-offset / (width * DRAG_RANGE).coerceAtLeast(1f)).coerceIn(-1f, 1f)
    }

    fun release(velocity: Float, width: Float, onCommit: (forward: Boolean) -> Unit) {
        val start = progress
        if (start == 0f) return
        val speed = -velocity / width.coerceAtLeast(1f)
        val direction =
            when {
                abs(speed) > COMMIT_VELOCITY -> sign(speed)
                abs(start) > COMMIT_PROGRESS -> sign(start)
                else -> 0f
            }
        job?.cancel()
        job =
            scope.launch {
                if (direction != 0f && direction * start >= 0f) {
                    animate(
                        start,
                        direction,
                        animationSpec = tween(LEAVE_MILLIS, easing = FastOutLinearInEasing),
                    ) { value, _ ->
                        progress = value
                    }
                    onCommit(direction > 0f)
                    progress = -direction
                }
                animate(
                    progress,
                    0f,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                ) { value, _ ->
                    progress = value.coerceIn(-1f, 1f)
                }
            }
    }

    fun contentEffect(): RenderEffect? =
        effects.getOrNull((abs(progress) * BLUR_LEVELS).roundToInt() - 1)
}

@Composable
internal fun rememberKeyguardPillPager(): KeyguardPillPager {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    return remember(scope, density) {
        val effects =
            if (ActivityManager.isHighEndGfx()) {
                List(BLUR_LEVELS) { level ->
                    val radius = with(density) { (3.dp * (level + 1)).toPx() }
                    BlurEffect(radius, radius, TileMode.Decal)
                }
            } else {
                emptyList()
            }
        KeyguardPillPager(scope, effects)
    }
}

internal fun Modifier.keyguardPillContent(pager: KeyguardPillPager): Modifier = graphicsLayer {
    val progress = pager.progress
    if (progress != 0f) {
        val split = abs(progress)
        translationX = -progress * size.width * 0.25f
        alpha = (1f - split * CONTENT_FADE).coerceIn(0f, 1f)
        scaleX = 1f - 0.08f * split
        scaleY = scaleX
        renderEffect = pager.contentEffect()
    }
}

internal fun Modifier.keyguardPillArcs(
    pager: KeyguardPillPager,
    visible: () -> Boolean,
): Modifier = drawBehind {
    if (!visible() || size.width <= size.height) return@drawBehind
    val fade = 1f - abs(pager.progress) * 4f
    if (fade <= 0f) return@drawBehind
    val radius = size.height / 2f + 6.dp.toPx()
    val arcSize = Size(radius * 2f, radius * 2f)
    val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
    val top = size.height / 2f - radius
    drawArc(
        color = ArcColor,
        startAngle = 180f - ARC_SWEEP / 2f,
        sweepAngle = ARC_SWEEP,
        useCenter = false,
        topLeft = Offset(size.height / 2f - radius, top),
        size = arcSize,
        alpha = fade,
        style = stroke,
    )
    drawArc(
        color = ArcColor,
        startAngle = -ARC_SWEEP / 2f,
        sweepAngle = ARC_SWEEP,
        useCenter = false,
        topLeft = Offset(size.width - size.height / 2f - radius, top),
        size = arcSize,
        alpha = fade,
        style = stroke,
    )
}
