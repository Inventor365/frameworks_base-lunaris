/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.popups.ui.compose

import android.graphics.drawable.Drawable
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeliveryDining
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.compose.ui.graphics.painter.rememberDrawablePainter
import com.android.systemui.islandevents.model.LiveActivityInfo
import com.android.systemui.islandevents.shared.LiveActivityType
import com.android.systemui.islandevents.shared.LiveManeuver
import com.android.systemui.islandevents.shared.LiveStage
import com.android.systemui.res.R
import com.android.systemui.statusbar.featurepods.popups.ui.model.trackFraction
import java.util.Date
import kotlinx.coroutines.delay

private const val MINUTE_MS = 60_000L

internal val LiveActivityType.accent: Color
    get() =
        when (this) {
            LiveActivityType.Navigation -> IosColors.Blue
            LiveActivityType.Delivery -> IosColors.Orange
            LiveActivityType.Ride -> IosColors.Green
        }

internal val LiveActivityType.accentText: Color
    @Composable
    get() = if (LocalLunarisBarColors.current.dark) accent else lerp(accent, Color.Black, 0.42f)

internal val TextStyle.numeric: TextStyle
    get() = copy(fontFeatureSettings = "tnum", textDirection = TextDirection.Content)

internal fun LiveActivityInfo.stageGlyph(stage: LiveStage?): ImageVector =
    when (stage) {
        LiveStage.Confirmed -> Icons.Filled.ShoppingBag
        LiveStage.Preparing ->
            if (content.isParcel) Icons.Filled.Inventory2 else Icons.Filled.Restaurant
        LiveStage.Delivered -> Icons.Filled.Home
        else ->
            when {
                type == LiveActivityType.Ride -> Icons.Filled.DirectionsCar
                content.isParcel -> Icons.Filled.LocalShipping
                else -> Icons.Filled.DeliveryDining
            }
    }

@Composable
internal fun rememberLiveEta(live: LiveActivityInfo): String? {
    val arrival = live.arrivalTimeMs ?: return live.content.eta
    val context = LocalContext.current
    var now by remember(arrival) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(arrival) {
        while (now < arrival) {
            delay((arrival - now - 1L) % MINUTE_MS + 1L)
            now = System.currentTimeMillis()
        }
    }
    val minutes = ((arrival - now).coerceAtLeast(0L) + MINUTE_MS - 1L) / MINUTE_MS
    return when {
        minutes >= 60L -> DateFormat.getTimeFormat(context).format(Date(arrival))
        minutes > 0L -> stringResource(R.string.lunaris_bar_minutes_value, minutes.toInt())
        else -> live.content.eta
    }
}

@Composable
internal fun <T> LiveSwap(
    value: T,
    animated: Boolean,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    contentKey: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    if (!animated) {
        Box(modifier, contentAlignment = contentAlignment) { content(value) }
        return
    }
    AnimatedContent(
        targetState = value,
        modifier = modifier,
        transitionSpec = {
            (slideInVertically(spring(dampingRatio = 0.72f, stiffness = 420f)) { it / 2 } +
                    fadeIn(tween(180)))
                .togetherWith(slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(120)))
                .using(SizeTransform(clip = false))
        },
        contentAlignment = contentAlignment,
        contentKey = contentKey,
        label = "live_swap",
    ) {
        content(it)
    }
}

@Composable
internal fun LiveText(
    text: String,
    style: TextStyle,
    color: Color,
    animated: Boolean,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    maxLines: Int = 1,
) {
    LiveSwap(value = text, animated = animated, modifier = modifier) {
        Text(
            text = it,
            style = style,
            fontWeight = fontWeight,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun rememberLiveFraction(target: Float, animated: Boolean): Animatable<Float, *> {
    val fraction = remember { Animatable(if (animated) 0f else target) }
    LaunchedEffect(target, animated) {
        if (animated) fraction.animateTo(target, spring(dampingRatio = 0.82f, stiffness = 90f))
        else fraction.snapTo(target)
    }
    return fraction
}

@Composable
internal fun rememberLivePhase(
    running: Boolean,
    durationMillis: Int,
    reverse: Boolean = false,
): () -> Float {
    if (!running) return { 0f }
    val transition = rememberInfiniteTransition(label = "live_phase")
    val phase =
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    tween(
                        durationMillis,
                        easing = if (reverse) FastOutSlowInEasing else LinearEasing,
                    ),
                    if (reverse) RepeatMode.Reverse else RepeatMode.Restart,
                ),
            label = "live_phase_value",
        )
    return { phase.value }
}

@Composable
internal fun LiveManeuverGlyph(
    live: LiveActivityInfo,
    color: Color,
    size: Dp,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    val image = live.image
    val maneuver = live.content.maneuver
    when {
        image != null && live.isImageGlyph ->
            LiveImage(image, modifier.size(size), ColorFilter.tint(color))
        maneuver == LiveManeuver.Arrive ->
            Icon(Icons.Filled.Place, null, modifier.size(size), tint = color)
        maneuver != null -> ManeuverArrow(maneuver, color, size, animated, modifier)
        image != null -> LiveImage(image, modifier.size(size))
        else -> Icon(Icons.Filled.Navigation, null, modifier.size(size), tint = color)
    }
}

@Composable
internal fun LiveImage(
    drawable: Drawable,
    modifier: Modifier = Modifier,
    colorFilter: ColorFilter? = null,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val copy = remember(drawable) { drawable.constantState?.newDrawable() ?: drawable }
    Image(
        painter = rememberDrawablePainter(copy),
        contentDescription = null,
        modifier = modifier,
        contentScale = contentScale,
        colorFilter = colorFilter,
    )
}

private class ManeuverPaths(val shaft: Path, val head: Path, val extra: Path?)

private fun maneuverPaths(maneuver: LiveManeuver): ManeuverPaths {
    val shaft = Path()
    val head = Path()
    var extra: Path? = null
    when (maneuver) {
        LiveManeuver.Left,
        LiveManeuver.Right -> {
            shaft.moveTo(17f, 20f)
            shaft.lineTo(17f, 12f)
            shaft.quadraticTo(17f, 8f, 13f, 8f)
            shaft.lineTo(5.5f, 8f)
            head.moveTo(9.5f, 4f)
            head.lineTo(5.5f, 8f)
            head.lineTo(9.5f, 12f)
        }
        LiveManeuver.SlightLeft,
        LiveManeuver.SlightRight -> {
            shaft.moveTo(15.5f, 20f)
            shaft.lineTo(15.5f, 15f)
            shaft.quadraticTo(15.5f, 12.5f, 13.7f, 10.7f)
            shaft.lineTo(7.5f, 4.5f)
            head.moveTo(7.5f, 10f)
            head.lineTo(7.5f, 4.5f)
            head.lineTo(13f, 4.5f)
        }
        LiveManeuver.SharpLeft,
        LiveManeuver.SharpRight -> {
            shaft.moveTo(17f, 20f)
            shaft.lineTo(17f, 7f)
            shaft.quadraticTo(17f, 3.5f, 14.4f, 6.1f)
            shaft.lineTo(6.5f, 14f)
            head.moveTo(6.5f, 8.5f)
            head.lineTo(6.5f, 14f)
            head.lineTo(12f, 14f)
        }
        LiveManeuver.UTurn -> {
            shaft.moveTo(17f, 20f)
            shaft.lineTo(17f, 9f)
            shaft.cubicTo(17f, 2.6f, 7f, 2.6f, 7f, 9f)
            shaft.lineTo(7f, 16f)
            head.moveTo(3.5f, 12.5f)
            head.lineTo(7f, 16f)
            head.lineTo(10.5f, 12.5f)
        }
        LiveManeuver.Roundabout -> {
            shaft.moveTo(9.5f, 20.5f)
            shaft.lineTo(9.5f, 16f)
            shaft.cubicTo(4f, 15.2f, 4f, 7.6f, 9.5f, 7f)
            shaft.cubicTo(11.3f, 6.8f, 12.4f, 7.4f, 13.4f, 8.4f)
            shaft.lineTo(18.5f, 3.5f)
            head.moveTo(13.5f, 3.5f)
            head.lineTo(18.5f, 3.5f)
            head.lineTo(18.5f, 8.5f)
            extra =
                Path().apply {
                    moveTo(14.2f, 11.5f)
                    cubicTo(14.2f, 14.2f, 12.2f, 16f, 9.5f, 16f)
                }
        }
        LiveManeuver.Merge -> {
            shaft.moveTo(6.5f, 20f)
            shaft.cubicTo(6.5f, 14f, 12f, 15f, 12f, 9f)
            shaft.lineTo(12f, 4.5f)
            head.moveTo(8f, 8.5f)
            head.lineTo(12f, 4.5f)
            head.lineTo(16f, 8.5f)
            extra =
                Path().apply {
                    moveTo(17.5f, 20f)
                    cubicTo(17.5f, 17f, 16f, 15.4f, 14.4f, 14.2f)
                }
        }
        LiveManeuver.Straight,
        LiveManeuver.Arrive -> {
            shaft.moveTo(12f, 20f)
            shaft.lineTo(12f, 4.5f)
            head.moveTo(7f, 9.5f)
            head.lineTo(12f, 4.5f)
            head.lineTo(17f, 9.5f)
        }
    }
    return ManeuverPaths(shaft, head, extra)
}

@Composable
private fun ManeuverArrow(
    maneuver: LiveManeuver,
    color: Color,
    size: Dp,
    animated: Boolean,
    modifier: Modifier,
) {
    val paths = remember(maneuver) { maneuverPaths(maneuver) }
    val measure = remember(maneuver) { PathMeasure().apply { setPath(paths.shaft, false) } }
    val trimmed = remember(maneuver) { Path() }
    val mirrored =
        maneuver == LiveManeuver.Right ||
            maneuver == LiveManeuver.SlightRight ||
            maneuver == LiveManeuver.SharpRight
    val reveal = remember(maneuver) { Animatable(if (animated) 0f else 1f) }
    LaunchedEffect(maneuver, animated) {
        if (animated) reveal.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        else reveal.snapTo(1f)
    }
    Canvas(modifier.size(size).scale(if (mirrored) -1f else 1f, 1f)) {
        val shaftReveal = (reveal.value / 0.75f).coerceIn(0f, 1f)
        val headReveal = ((reveal.value - 0.6f) / 0.4f).coerceIn(0f, 1f)
        val stroke = Stroke(width = 2.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        trimmed.rewind()
        measure.getSegment(0f, measure.length * shaftReveal, trimmed, true)
        scale(this.size.width / 24f, this.size.height / 24f, pivot = Offset.Zero) {
            paths.extra?.let {
                drawPath(it, color.copy(alpha = color.alpha * 0.45f), style = stroke)
            }
            drawPath(trimmed, color, style = stroke)
            drawPath(paths.head, color.copy(alpha = color.alpha * headReveal), style = stroke)
        }
    }
}

@Composable
internal fun LiveActivityChipGlyph(
    live: LiveActivityInfo,
    size: Dp,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = live.type.accent
    val motion = animated && !LocalLunarisBarState.current.settings.isReducedMotion
    if (live.type == LiveActivityType.Navigation) {
        LiveSwap(
            value = live,
            animated = motion,
            modifier = modifier.size(size),
            contentAlignment = Alignment.Center,
            contentKey = { it.content.maneuver to it.content.headline },
        ) {
            LiveManeuverGlyph(it, accent, size, animated = motion)
        }
        return
    }
    val fraction = live.trackFraction
    if (fraction == null && !live.indeterminate) {
        Box(modifier.size(size), contentAlignment = Alignment.Center) {
            Icon(
                live.stageGlyph(live.content.stage),
                null,
                Modifier.size(size * 0.86f),
                tint = accent,
            )
        }
        return
    }
    IosCircularProgressRing(
        progress = fraction?.coerceAtLeast(0.06f) ?: 0.3f,
        color = accent,
        size = size,
        strokeWidth = 2.dp,
        indeterminate = fraction == null && motion,
        modifier = modifier,
    ) {
        Icon(
            live.stageGlyph(live.content.stage),
            null,
            Modifier.size(size * 0.56f),
            tint = accent,
        )
    }
}

@Composable
internal fun LiveActivityChipText(
    live: LiveActivityInfo,
    fallback: String?,
    color: Color,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    val eta = if (live.type == LiveActivityType.Navigation) null else rememberLiveEta(live)
    val value = eta ?: fallback
    if (value.isNullOrBlank()) return
    LiveText(
        text = value,
        style = MaterialTheme.typography.labelLarge.numeric,
        color = color,
        animated = animated && !LocalLunarisBarState.current.settings.isReducedMotion,
        modifier = modifier,
    )
}
