/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.info.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.compose.ui.graphics.painter.rememberDrawablePainter
import com.android.systemui.res.R
import com.android.systemui.statusbar.featurepods.info.shared.model.InfoModel
import com.android.systemui.statusbar.featurepods.popups.ui.compose.IosPillButton
import com.android.systemui.statusbar.featurepods.popups.ui.compose.LunarisBarMorphSlot
import com.android.systemui.statusbar.featurepods.popups.ui.compose.iosElevatedContainer
import com.android.systemui.statusbar.featurepods.popups.ui.compose.iosNeutralContainer
import com.android.systemui.statusbar.featurepods.popups.ui.compose.iosPrimaryText
import com.android.systemui.statusbar.featurepods.popups.ui.compose.iosSecondaryText
import com.android.systemui.statusbar.featurepods.popups.ui.compose.lunarisBarMorphTarget
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupContentModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun InfoPopup(
    content: PopupContentModel.Info,
    compact: Boolean = false,
    onDismiss: () -> Unit = {},
) {
    val open: (() -> Unit)? =
        content.onOpen?.let { action ->
            {
                onDismiss()
                action()
            }
        }
    when (val info = content.model) {
        is InfoModel.Weather -> WeatherCard(info, compact, open)
        is InfoModel.WeatherAlert ->
            WeatherAlertCard(info, compact, open) {
                onDismiss()
                content.onDismissAlert?.invoke()
            }
        is InfoModel.Calendar -> CalendarCard(info, compact, open)
        is InfoModel.Steps -> StepsCard(info, compact)
    }
}

@Composable
private fun InfoCard(
    compact: Boolean,
    onOpen: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            Modifier.widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(enabled = onOpen != null) { onOpen?.invoke() }
                .padding(
                    horizontal = if (compact) 16.dp else 20.dp,
                    vertical = if (compact) 12.dp else 14.dp,
                ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun InfoBadge(icon: ImageVector, accent: Color, compact: Boolean) {
    Box(
        modifier =
            Modifier.size(if (compact) 38.dp else 42.dp)
                .lunarisBarMorphTarget(LunarisBarMorphSlot.Leading)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun numberStyle(compact: Boolean): TextStyle =
    MaterialTheme.typography.headlineSmall.copy(
        fontFeatureSettings = "tnum",
        fontSize = if (compact) 24.sp else 28.sp,
        fontWeight = FontWeight.Medium,
    )

@Composable
private fun cappedLabel(max: Dp): TextStyle {
    val style = MaterialTheme.typography.labelLarge
    return with(LocalDensity.current) {
        if (style.fontSize.toDp() <= max) style
        else style.copy(fontSize = max.toSp(), lineHeight = (max * 1.4f).toSp())
    }
}

@Composable
private fun WeatherCard(info: InfoModel.Weather, compact: Boolean, onOpen: (() -> Unit)?) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val label = cappedLabel(if (compact) 14.dp else 16.dp)
    InfoCard(compact, onOpen) {
        Box(Modifier.fillMaxWidth()) {
            TemperatureDial(info, Modifier.padding(top = 10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(56.dp),
            ) {
                Text(
                    info.condition.uppercase(Locale.getDefault()),
                    color = primary,
                    style = label,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    info.feelsLike?.let { feelsLikeText(it, primary) }
                        ?: buildAnnotatedString {},
                    color = secondary,
                    style = label,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (!compact && info.forecast.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                info.forecast.forEach { ForecastTile(it, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun feelsLikeText(value: String, valueColor: Color) = buildAnnotatedString {
    val text =
        stringResource(R.string.dynamic_island_weather_feels_like, value)
            .uppercase(Locale.getDefault())
    append(text)
    val start = text.lastIndexOf(value)
    if (start >= 0) {
        addStyle(
            SpanStyle(color = valueColor, fontWeight = FontWeight.SemiBold),
            start,
            start + value.length,
        )
    }
}

@Composable
private fun TemperatureDial(info: InfoModel.Weather, modifier: Modifier = Modifier) {
    val content = iosPrimaryText()
    val lowColor = InfoAccent.Low.on(content)
    val highColor = InfoAccent.High.on(content)
    val low = info.low?.toFloatOrNull()
    val high = info.high?.toFloatOrNull()
    val current = info.temperature.toFloatOrNull()
    val temperatureStyle =
        with(LocalDensity.current) {
            MaterialTheme.typography.headlineSmall.copy(
                fontSize = 26.dp.toSp(),
                lineHeight = 28.dp.toSp(),
            )
        }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxWidth().height(DialHeight)) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height + 8.dp.toPx())
                val outer = 76.dp.toPx()
                val inner = 56.dp.toPx()

                fun line(angle: Float, from: Float, to: Float, color: Color, width: Float) {
                    val radians = Math.toRadians(angle.toDouble())
                    val direction = Offset(cos(radians).toFloat(), sin(radians).toFloat())
                    drawLine(
                        color = color,
                        start = center + direction * from,
                        end = center + direction * to,
                        strokeWidth = width,
                        cap = StrokeCap.Round,
                    )
                }

                for (ring in 1..2) {
                    val radius = outer + ring * 9.dp.toPx()
                    for (start in listOf(180f + DIAL_EDGE, 270f + RING_GAP)) {
                        drawArc(
                            color = content.copy(alpha = 0.12f / ring),
                            startAngle = start,
                            sweepAngle = 90f - DIAL_EDGE - RING_GAP,
                            useCenter = false,
                            topLeft = center - Offset(radius, radius),
                            size = Size(radius * 2f, radius * 2f),
                            style = Stroke(1.dp.toPx()),
                        )
                    }
                }

                val hasRange = low != null && high != null && current != null && high > low
                val reach =
                    if (hasRange) maxOf(current!! - low!!, high!! - current, 1f) else 1f
                for (i in 0 until DIAL_TICKS) {
                    val offset = i / (DIAL_TICKS - 1f) * 2f - 1f
                    val temperature = (current ?: 0f) + offset * reach
                    val lit = hasRange && temperature in low!!..high!!
                    val color =
                        if (lit)
                            lerp(lowColor, highColor, (temperature - low!!) / (high!! - low))
                                .copy(alpha = 1f - 0.45f * abs(offset))
                        else content.copy(alpha = 0.18f)
                    line(
                        270f + offset * (90f - DIAL_EDGE),
                        inner,
                        outer,
                        color,
                        2.dp.toPx(),
                    )
                }
                line(270f, 20.dp.toPx(), outer + 6.dp.toPx(), content, 3.dp.toPx())
            }
            Text(
                "${info.temperature}°",
                color = content,
                style = temperatureStyle,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            if (!info.low.isNullOrEmpty() && !info.high.isNullOrEmpty()) {
                Text(
                    stringResource(R.string.dynamic_island_weather_low, info.low),
                    color = lowColor,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
                Text(
                    stringResource(R.string.dynamic_island_weather_high, info.high),
                    color = highColor,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
        }
    }
}

@Composable
private fun ForecastTile(day: InfoModel.Weather.Day, modifier: Modifier = Modifier) {
    val content = iosPrimaryText()
    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(16.dp))
                .background(iosElevatedContainer())
                .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            day.label.uppercase(Locale.getDefault()),
            color = iosSecondaryText(),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
        if (day.icon != null) {
            Image(
                painter = rememberDrawablePainter(day.icon),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            "${day.high}°",
            color = content,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            "${day.low}°",
            color = iosSecondaryText(),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

@Composable
private fun WeatherAlertCard(
    info: InfoModel.WeatherAlert,
    compact: Boolean,
    onOpen: (() -> Unit)?,
    onDismissAlert: () -> Unit,
) {
    val primary = iosPrimaryText()
    val accent = info.accent.on(primary)
    InfoCard(compact, onOpen) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoBadge(Icons.Filled.Warning, accent, compact)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    stringResource(R.string.dynamic_island_weather_alert),
                    color = accent,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
                Text(
                    info.title,
                    color = primary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IosPillButton(
                label = stringResource(R.string.dismiss_dialog),
                containerColor = iosNeutralContainer(),
                contentColor = primary,
                height = 34.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                onClick = onDismissAlert,
            )
        }
        if (info.description.isNotBlank()) {
            Text(
                info.description,
                color = primary.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (compact) 2 else 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact) {
            Text(
                info.source ?: stringResource(R.string.dynamic_island_weather_notice_source),
                color = iosSecondaryText(),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CalendarCard(info: InfoModel.Calendar, compact: Boolean, onOpen: (() -> Unit)?) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val accent = InfoAccent.Date.on(primary)
    val locale = Locale.getDefault()
    InfoCard(compact, onOpen) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoBadge(Icons.Filled.CalendarMonth, accent, compact)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    DateTimeFormatter.ofPattern("LLLL", locale).format(info.today),
                    color = primary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    DateTimeFormatter.ofPattern("EEEE", locale).format(info.today),
                    color = secondary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
            Text(
                formatCount(info.today.dayOfMonth),
                color = accent,
                style = numberStyle(compact),
                maxLines = 1,
            )
        }
        WeekStrip(info.today, locale, accent)
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(iosElevatedContainer())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (info.entries.isEmpty()) {
                Text(
                    stringResource(R.string.dynamic_island_calendar_no_events),
                    color = secondary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            info.entries.take(if (compact) 1 else info.entries.size).forEach { entry ->
                CalendarEntry(entry, accent)
            }
        }
    }
}

@Composable
private fun CalendarEntry(entry: InfoModel.Calendar.Entry, accent: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Spacer(Modifier.width(3.dp).height(16.dp).background(accent, RoundedCornerShape(2.dp)))
        Text(
            entry.title,
            color = iosPrimaryText(),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (entry.time.isNotEmpty()) {
            Text(
                entry.time,
                color = iosSecondaryText(),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WeekStrip(today: LocalDate, locale: Locale, accent: Color) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val start = today.with(WeekFields.of(locale).dayOfWeek(), 1)
    Row(Modifier.fillMaxWidth()) {
        for (i in 0L until 7L) {
            val day = start.plusDays(i)
            val isToday = day == today
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    day.dayOfWeek.getDisplayName(DayStyle.NARROW_STANDALONE, locale),
                    color = secondary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
                Box(
                    modifier =
                        Modifier.size(28.dp)
                            .background(if (isToday) accent else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        formatCount(day.dayOfMonth),
                        color = if (isToday) Color.White else primary,
                        style = cappedLabel(15.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun StepsCard(info: InfoModel.Steps, compact: Boolean) {
    val primary = iosPrimaryText()
    val accent = InfoAccent.Steps.on(primary)
    InfoCard(compact, onOpen = null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoBadge(Icons.Filled.DirectionsWalk, accent, compact)
            Column {
                Text(
                    formatCount(info.count),
                    color = accent,
                    style = numberStyle(compact),
                    maxLines = 1,
                )
                Text(
                    stringResource(R.string.dynamic_island_steps),
                    color = iosSecondaryText(),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
            HourBars(info.hours, accent, primary, Modifier.weight(1f).height(44.dp))
        }
    }
}

@Composable
private fun HourBars(hours: List<Int>, accent: Color, content: Color, modifier: Modifier) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Canvas(modifier) {
            if (hours.isEmpty()) return@Canvas
            val slot = size.width / hours.size
            val width = slot * 0.6f
            val most = hours.max().coerceAtLeast(1)
            val shortest = 3.dp.toPx()
            hours.forEachIndexed { hour, steps ->
                val height = (size.height * steps / most).coerceAtLeast(shortest)
                drawRoundRect(
                    color = if (steps > 0) accent else content.copy(alpha = 0.18f),
                    topLeft = Offset(slot * hour + (slot - width) / 2f, size.height - height),
                    size = Size(width, height),
                    cornerRadius = CornerRadius(width / 2f),
                )
            }
        }
    }
}

private val DialHeight = 112.dp
private const val DIAL_TICKS = 45
private const val DIAL_EDGE = 12f
private const val RING_GAP = 17f
