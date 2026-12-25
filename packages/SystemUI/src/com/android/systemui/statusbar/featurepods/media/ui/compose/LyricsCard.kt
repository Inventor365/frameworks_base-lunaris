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

package com.android.systemui.statusbar.featurepods.media.ui.compose

import android.os.SystemClock
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.android.systemui.statusbar.featurepods.media.shared.model.MediaControlChipModel
import com.android.systemui.statusbar.featurepods.popups.ui.compose.LocalLunarisBarColors
import com.android.systemui.statusbar.featurepods.popups.ui.compose.LocalLunarisBarState
import com.android.systemui.statusbar.featurepods.popups.ui.compose.LunarisBarSurface
import kotlinx.coroutines.delay

private val LyricsCardHeight = 132.dp
private val LyricLinePadding = 6.dp
private val LyricLineHeight = 24.sp
private val LyricEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val LYRIC_SCROLL_MS = 450
private const val LYRIC_FOCUS_MS = 300
private const val INTERLUDE_MS = 4_000L
private const val INTERLUDE_TEXT = "\u266A"

data class LyricLine(val timestampMs: Long, val text: String)

@Composable
fun LyricsCard(
    model: MediaControlChipModel,
    modifier: Modifier = Modifier,
    useRedesignedMedia: Boolean = false,
) {
    val lyricLines = remember(model.syncedLyrics) { parseLrc(model.syncedLyrics.orEmpty()) }
    val plainLyrics = model.lyrics.orEmpty()
    if (lyricLines.isEmpty() && plainLyrics.isBlank()) return

    val settings = LocalLunarisBarState.current.settings
    val colors = LocalLunarisBarColors.current
    LunarisBarSurface(
        modifier = modifier.widthIn(max = 480.dp).fillMaxWidth().height(LyricsCardHeight)
    ) {
        if (lyricLines.isNotEmpty()) {
            SyncedLyrics(
                model = model,
                lines = lyricLines,
                activeColor = colors.accent,
                contentColor = colors.content,
                reducedMotion = settings.isReducedMotion,
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp),
                modifier = Modifier.fillMaxSize().fadingEdges(),
            ) {
                item {
                    Text(
                        text = plainLyrics,
                        color = colors.content.copy(alpha = 0.8f),
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncedLyrics(
    model: MediaControlChipModel,
    lines: List<LyricLine>,
    activeColor: Color,
    contentColor: Color,
    reducedMotion: Boolean,
) {
    val activeIndex = rememberActiveLyricIndex(model, lines)
    val halfLine =
        with(LocalDensity.current) {
            (LyricLineHeight.toPx() / 2 + LyricLinePadding.toPx()).toInt()
        }
    val listState = remember(lines) { LazyListState(activeIndex.coerceAtLeast(0), halfLine) }
    var settled by remember(lines) { mutableStateOf(false) }

    LaunchedEffect(lines, activeIndex) {
        val target = activeIndex.coerceAtLeast(0)
        val animate = settled && !reducedMotion
        settled = true
        if (listState.distanceToCenter(target) == null || !animate) {
            if (animate) listState.animateScrollToItem(target, halfLine)
            else listState.scrollToItem(target, halfLine)
        }
        val distance = listState.distanceToCenter(target) ?: return@LaunchedEffect
        if (animate) listState.animateScrollBy(distance, tween(LYRIC_SCROLL_MS, 0, LyricEasing))
        else listState.scrollBy(distance)
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = LyricsCardHeight / 2),
        modifier = Modifier.fillMaxSize().fadingEdges(),
    ) {
        itemsIndexed(lines) { index, line ->
            val active = index == activeIndex
            LyricText(
                text = line.text,
                active = active,
                color = if (active) activeColor else contentColor,
                reducedMotion = reducedMotion,
            )
        }
    }
}

@Composable
private fun LyricText(text: String, active: Boolean, color: Color, reducedMotion: Boolean) {
    val focus by
        animateFloatAsState(
            targetValue = if (active) 1f else 0f,
            animationSpec = tween(if (reducedMotion) 0 else LYRIC_FOCUS_MS, 0, LyricEasing),
            label = "lyric_focus",
        )
    var rtl by remember(text) { mutableStateOf(false) }
    Text(
        text = text,
        color = color,
        fontSize = 18.sp,
        lineHeight = LyricLineHeight,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Start,
        onTextLayout = { rtl = it.getParagraphDirection(0) == ResolvedTextDirection.Rtl },
        modifier =
            Modifier.fillMaxWidth().padding(vertical = LyricLinePadding).graphicsLayer {
                val scale = lerp(0.86f, 1f, focus)
                scaleX = scale
                scaleY = scale
                alpha = lerp(0.45f, 1f, focus)
                transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0.5f)
            },
    )
}

@Composable
private fun rememberActiveLyricIndex(model: MediaControlChipModel, lines: List<LyricLine>): Int {
    var activeIndex by
        remember(lines, model.packageName, model.songName) {
            mutableIntStateOf(lines.indexAt(model.currentPositionMs()))
        }
    LaunchedEffect(
        lines,
        model.packageName,
        model.songName,
        model.positionMs,
        model.positionUpdateTimeMs,
        model.isPlaying,
        model.playbackSpeed,
    ) {
        val basePosition = model.currentPositionMs()
        val start = SystemClock.elapsedRealtime()
        val speed = if (model.isPlaying) model.playbackSpeed.coerceAtLeast(0f) else 0f
        while (true) {
            val position =
                basePosition + ((SystemClock.elapsedRealtime() - start) * speed).toLong()
            activeIndex = lines.indexAt(position)
            if (speed == 0f) break
            val next = lines.getOrNull(activeIndex + 1) ?: break
            delay(((next.timestampMs - position) / speed).toLong().coerceIn(16L, 1_000L))
        }
    }
    return activeIndex
}

private fun List<LyricLine>.indexAt(positionMs: Long): Int =
    indexOfLast { it.timestampMs <= positionMs }

private fun LazyListState.distanceToCenter(index: Int): Float? {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
    return item.offset + item.size / 2f - (info.viewportStartOffset + info.viewportEndOffset) / 2f
}

private fun Modifier.fadingEdges(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val mask =
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.24f to Color.Black,
                    0.76f to Color.Black,
                    1f to Color.Transparent,
                )
            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }

private fun parseLrc(lrcText: String): List<LyricLine> {
    val lines = mutableListOf<LyricLine>()
    val pattern = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?\\](.*)")
    lrcText.split("\n").forEach { lineStr ->
        val match = pattern.matchEntire(lineStr.trim())
        if (match != null) {
            val min =
                match.groupValues[1].toLongOrNull()?.takeIf { it < Long.MAX_VALUE / 60000L }
                    ?: return@forEach
            val sec = match.groupValues[2].toLongOrNull()?.takeIf { it < 60L } ?: return@forEach
            val fracMs = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            val timestampMs = (min * 60 + sec) * 1000L + fracMs
            lines.add(LyricLine(timestampMs, match.groupValues[4].trim()))
        }
    }
    return lines.sortedBy { it.timestampMs }.withInterludes()
}

private val LyricLine.isSung: Boolean
    get() = text.isNotEmpty() && text != INTERLUDE_TEXT

private fun List<LyricLine>.withInterludes(): List<LyricLine> {
    val sung = filter { it.isSung }
    val first = sung.firstOrNull() ?: return emptyList()
    val result = mutableListOf<LyricLine>()
    if (first.timestampMs >= INTERLUDE_MS) result.add(LyricLine(0L, INTERLUDE_TEXT))
    var nextSung = 0
    for (line in this) {
        if (line.isSung) {
            nextSung++
            result.add(line)
        } else if (nextSung > 0 && result.last().isSung) {
            val next = sung.getOrNull(nextSung)
            if (next == null || next.timestampMs - line.timestampMs >= INTERLUDE_MS) {
                result.add(LyricLine(line.timestampMs, INTERLUDE_TEXT))
            }
        }
    }
    return result
}
