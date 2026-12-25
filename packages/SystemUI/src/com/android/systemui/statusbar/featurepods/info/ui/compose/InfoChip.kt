/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.info.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.compose.ui.graphics.painter.rememberDrawablePainter
import com.android.systemui.statusbar.featurepods.info.shared.model.InfoModel
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class InfoAccent(private val onDark: Color, private val onLight: Color) {
    Low(Color(0xFF5AAEF0), Color(0xFF0B65C2)),
    High(Color(0xFFF4935A), Color(0xFFB84A00)),
    Date(Color(0xFFFF453A), Color(0xFFC4201A)),
    Steps(Color(0xFF93E43E), Color(0xFF2B7A1F)),
    Notice(Color(0xFFFF9F0A), Color(0xFF9A5B00)),
    Severe(Color(0xFFFF453A), Color(0xFFC4201A));

    fun on(content: Color): Color = if (content.luminance() > 0.5f) onDark else onLight
}

internal val InfoModel.accent: InfoAccent
    get() =
        when (this) {
            is InfoModel.Weather -> InfoAccent.Low
            is InfoModel.WeatherAlert ->
                if (isSevere) InfoAccent.Severe else InfoAccent.Notice
            is InfoModel.Calendar -> InfoAccent.Date
            is InfoModel.Steps -> InfoAccent.Steps
        }

@Composable
internal fun InfoGlyph(info: InfoModel, size: Dp, color: Color, modifier: Modifier = Modifier) {
    val accent = info.accent.on(color)
    when (info) {
        is InfoModel.Weather ->
            if (info.icon != null)
                Image(
                    painter = rememberDrawablePainter(info.icon),
                    contentDescription = null,
                    modifier = modifier.size(size),
                )
            else Icon(Icons.Filled.Cloud, null, modifier.size(size), tint = color)
        is InfoModel.WeatherAlert ->
            Icon(Icons.Filled.Warning, null, modifier.size(size * 0.9f), tint = accent)
        is InfoModel.Calendar ->
            Icon(Icons.Filled.CalendarMonth, null, modifier.size(size * 0.9f), tint = color)
        is InfoModel.Steps ->
            Box(
                modifier.size(size).background(accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.DirectionsWalk,
                    null,
                    Modifier.size(size * 0.72f),
                    tint = if (color.luminance() > 0.5f) Color.Black else Color.White,
                )
            }
    }
}

@Composable
internal fun InfoChipLeading(
    info: InfoModel,
    size: Dp,
    color: Color,
    modifier: Modifier = Modifier,
) {
    if (info !is InfoModel.Weather) {
        InfoGlyph(info, size, color, modifier)
        return
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        InfoGlyph(info, size, color)
        Text(
            "${info.temperature}°",
            color = color,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun InfoChipTrailing(
    info: InfoModel,
    size: Dp,
    color: Color,
    accented: Boolean,
    modifier: Modifier = Modifier,
) {
    fun tint(accent: InfoAccent) = if (accented) accent.on(color) else color
    val style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
    when (info) {
        is InfoModel.Weather -> {
            if (info.low.isNullOrEmpty() || info.high.isNullOrEmpty()) return
            val small =
                with(LocalDensity.current) {
                    style.copy(
                        fontSize = (size * 0.5f).toSp(),
                        lineHeight = (size * 0.55f).toSp(),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            Row(
                modifier = modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(info.high, color = tint(InfoAccent.High), style = small, maxLines = 1)
                    Text(info.low, color = tint(InfoAccent.Low), style = small, maxLines = 1)
                }
                RangeArc(info, size, color)
            }
        }
        is InfoModel.WeatherAlert ->
            Text(
                info.title,
                color = tint(info.accent),
                style = style,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier,
            )
        is InfoModel.Calendar ->
            Text(
                buildAnnotatedString {
                    val locale = Locale.getDefault()
                    append(
                        DateTimeFormatter.ofPattern("LLL", locale)
                            .format(info.today)
                            .uppercase(locale)
                    )
                    append(" ")
                    withStyle(SpanStyle(tint(InfoAccent.Date))) {
                        append(formatCount(info.today.dayOfMonth))
                    }
                },
                color = color,
                style = style,
                maxLines = 1,
                softWrap = false,
                modifier = modifier,
            )
        is InfoModel.Steps ->
            Text(
                formatCount(info.count),
                color = tint(InfoAccent.Steps),
                style = style,
                maxLines = 1,
                softWrap = false,
                modifier = modifier,
            )
    }
}

@Composable
private fun RangeArc(info: InfoModel.Weather, height: Dp, color: Color) {
    val low = info.low?.toFloatOrNull()
    val high = info.high?.toFloatOrNull()
    val current = info.temperature.toFloatOrNull()
    val fraction =
        if (low != null && high != null && current != null && high > low)
            ((current - low) / (high - low)).coerceIn(0f, 1f)
        else 0f
    val fill = InfoAccent.High.on(color)
    Canvas(Modifier.size(width = height * 0.28f, height = height)) {
        val stroke = 1.5.dp.toPx()
        val diameter = size.height - stroke
        val topLeft = Offset(size.width - stroke / 2f - diameter, stroke / 2f)
        fun arc(color: Color, sweep: Float) =
            drawArc(
                color = color,
                startAngle = ARC_SWEEP / 2f,
                sweepAngle = -sweep,
                useCenter = false,
                topLeft = topLeft,
                size = Size(diameter, diameter),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        arc(color.copy(alpha = 0.28f), ARC_SWEEP)
        if (fraction > 0f) arc(fill, ARC_SWEEP * fraction)
    }
}

internal fun formatCount(count: Int): String = NumberFormat.getIntegerInstance().format(count)

private const val ARC_SWEEP = 100f
