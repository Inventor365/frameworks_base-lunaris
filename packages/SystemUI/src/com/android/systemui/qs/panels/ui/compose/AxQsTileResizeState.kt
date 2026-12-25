/*
 * Copyright (C) 2025-2026 AxionOS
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
package com.android.systemui.qs.panels.ui.compose

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.android.systemui.qs.panels.shared.model.AxQsSpan
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Stable
internal class AxQsTileResizeState(private val scope: CoroutineScope) {
    var itemId by mutableStateOf<String?>(null)
        private set

    var resizing by mutableStateOf(false)
        private set

    var session by mutableIntStateOf(0)
        private set

    var slot by mutableStateOf(Rect.Zero)
        private set

    var shape by mutableStateOf<Shape>(RectangleShape)

    private var live by mutableStateOf(Rect.Zero)
    private var settleJob: Job? = null

    fun liveBounds(id: String): Rect? = if (itemId == id) live else null

    fun begin(id: String, slot: Rect) {
        settleJob?.cancel()
        session++
        itemId = id
        this.slot = slot
        live = slot
        resizing = true
    }

    fun resizeTo(size: Size) {
        if (resizing) live = Rect(live.topLeft, size)
    }

    fun moveSlot(slot: Rect) {
        this.slot = slot
    }

    fun settle() {
        if (!resizing) return
        resizing = false
        settleJob =
            scope.launch {
                animate(
                    typeConverter = Rect.VectorConverter,
                    initialValue = live,
                    targetValue = slot,
                    animationSpec = AxQsResizeSpring,
                ) { value, _ ->
                    live = value
                }
                itemId = null
            }
    }
}

@Composable
internal fun rememberAxQsTileResizeState(): AxQsTileResizeState {
    val scope = rememberCoroutineScope()
    return remember(scope) { AxQsTileResizeState(scope) }
}

internal fun Modifier.axQsLiveResize(id: String, state: AxQsTileResizeState): Modifier =
    layout { measurable, constraints ->
        val live = state.liveBounds(id)
        if (live == null) {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        } else {
            val slot = state.slot
            val placeable =
                measurable.measure(
                    Constraints.fixed(
                        live.width.roundToInt().coerceAtLeast(0),
                        live.height.roundToInt().coerceAtLeast(0),
                    )
                )
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.placeRelative(
                    (live.left - slot.left).roundToInt(),
                    (live.top - slot.top).roundToInt(),
                )
            }
        }
    }

@Composable
internal fun Modifier.axQsResizePlaceholder(state: AxQsTileResizeState, color: Color): Modifier {
    val alpha =
        animateFloatAsState(
            targetValue = if (state.resizing) 1f else 0f,
            animationSpec = tween(if (state.resizing) 160 else 260),
            label = "AxQsResizePlaceholderAlpha",
        )
    val slot =
        key(state.session) {
            animateRectAsState(
                targetValue = state.slot,
                animationSpec = AxQsResizeSpring,
                label = "AxQsResizePlaceholderBounds",
            )
        }
    return drawBehind {
        val currentAlpha = alpha.value
        if (currentAlpha <= 0f) return@drawBehind
        val bounds = slot.value
        val left = if (layoutDirection == LayoutDirection.Ltr) bounds.left else size.width - bounds.right
        val outline =
            state.shape.createOutline(
                Size(bounds.width.coerceAtLeast(0f), bounds.height.coerceAtLeast(0f)),
                layoutDirection,
                this,
            )
        translate(left, bounds.top) {
            drawOutline(outline = outline, color = color, alpha = currentAlpha)
        }
    }
}

@Composable
internal fun AxQsSpanCrossfade(
    span: AxQsSpan,
    modifier: Modifier = Modifier,
    content: @Composable (AxQsSpan) -> Unit,
) {
    AnimatedContent(
        targetState = span,
        modifier = modifier,
        transitionSpec = {
            fadeIn(tween(SPAN_CROSSFADE_MS))
                .togetherWith(fadeOut(tween(80, delayMillis = SPAN_CROSSFADE_MS)))
                .using(null)
        },
        label = "AxQsSpanCrossfade",
    ) { targetSpan ->
        val blur =
            transition.animateDp(
                transitionSpec = { tween(SPAN_CROSSFADE_MS) },
                label = "AxQsSpanCrossfadeBlur",
            ) { state ->
                if (state == EnterExitState.Visible) 0.dp else 10.dp
            }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val radius = blur.value.toPx()
                renderEffect =
                    if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Clamp) else null
            }
        ) {
            content(targetSpan)
        }
    }
}

internal fun axQsRubberBand(value: Float, min: Float, max: Float, limit: Float): Float {
    fun resist(overshoot: Float): Float =
        limit * (1f - 1f / (overshoot * RUBBER_BAND_TENSION / limit + 1f))
    return when {
        value > max -> max + resist(value - max)
        value < min -> min - resist(min - value)
        else -> value
    }
}

internal val AxQsResizeSpring =
    spring(
        dampingRatio = 0.74f,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = Rect(0.5f, 0.5f, 0.5f, 0.5f),
    )

private const val SPAN_CROSSFADE_MS = 220
private const val RUBBER_BAND_TENSION = 0.55f
