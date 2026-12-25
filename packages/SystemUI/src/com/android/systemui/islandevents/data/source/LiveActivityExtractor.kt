/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.islandevents.data.source

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.android.systemui.islandevents.model.LiveActivityInfo
import com.android.systemui.islandevents.model.LiveTrackPoint
import com.android.systemui.islandevents.model.LiveTrackSegment
import com.android.systemui.islandevents.shared.LiveActivityParser
import com.android.systemui.islandevents.shared.LiveActivityType
import kotlin.math.abs

internal object LiveActivityExtractor {
    private const val KEY_LENGTH = "length"
    private const val KEY_POSITION = "position"
    private const val KEY_COLOR = "colorInt"
    private const val MIN_ARRIVAL_MS = 60_000L
    private const val MAX_ARRIVAL_MS = 24 * 60 * 60_000L
    private const val SAMPLE_SIZE = 24
    private const val GLYPH_MIN_TRANSPARENT = 0.35f
    private const val GLYPH_MAX_DEVIATION = 26
    private const val GLYPH_TRANSPARENT_ALPHA = 32
    private const val GLYPH_OPAQUE_ALPHA = 200

    fun classify(sbn: StatusBarNotification, isPromotable: Boolean): LiveActivityType? {
        val notification = sbn.notification ?: return null
        val extras = notification.extras ?: return null
        return LiveActivityParser.classify(
            packageName = sbn.packageName,
            isNavigationCategory = notification.category == Notification.CATEGORY_NAVIGATION,
            isStructured =
                isPromotable || notification.isStyle(Notification.ProgressStyle::class.java),
            texts =
                listOf(
                    extras.text(Notification.EXTRA_TITLE),
                    extras.text(Notification.EXTRA_TEXT),
                    extras.text(Notification.EXTRA_SUB_TEXT),
                    extras.text(Notification.EXTRA_BIG_TEXT),
                ),
        )
    }

    fun extract(
        context: Context,
        sbn: StatusBarNotification,
        type: LiveActivityType,
        shortText: String,
        appName: String,
        progress: Float?,
        indeterminate: Boolean,
    ): LiveActivityInfo {
        val notification = sbn.notification
        val extras = notification.extras
        val image = notification.getLargeIcon()?.load(context)
        val segments = segments(extras)
        val length = segments.sumOf { it.first }.coerceAtLeast(1).toFloat()
        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0).coerceAtLeast(1).toFloat()
        return LiveActivityInfo(
            type = type,
            content =
                LiveActivityParser.parse(
                    type = type,
                    shortText = shortText,
                    title = extras.text(Notification.EXTRA_TITLE),
                    text = extras.text(Notification.EXTRA_TEXT),
                    subText = extras.text(Notification.EXTRA_SUB_TEXT),
                    bigText = extras.text(Notification.EXTRA_BIG_TEXT),
                    appName = appName,
                    progress = progress,
                ),
            progress = progress,
            indeterminate = indeterminate,
            segments =
                segments
                    .takeIf { it.size > 1 }
                    ?.map { (weight, color) -> LiveTrackSegment(weight / length, color) }
                    .orEmpty(),
            points =
                bundles(extras, Notification.EXTRA_PROGRESS_POINTS)
                    .map {
                        LiveTrackPoint(
                            position = it.getInt(KEY_POSITION) / max,
                            color = it.getInt(KEY_COLOR, Notification.COLOR_DEFAULT),
                        )
                    }
                    .filter { it.position > 0f && it.position < 1f },
            arrivalTimeMs = arrivalTime(notification, extras),
            image = image,
            isImageGlyph = image != null && isGlyph(image),
            trackerIcon =
                extras
                    .getParcelable(Notification.EXTRA_PROGRESS_TRACKER_ICON, Icon::class.java)
                    ?.load(context),
        )
    }

    private fun segments(extras: Bundle): List<Pair<Int, Int>> =
        bundles(extras, Notification.EXTRA_PROGRESS_SEGMENTS)
            .map {
                it.getInt(KEY_LENGTH) to it.getInt(KEY_COLOR, Notification.COLOR_DEFAULT)
            }
            .filter { it.first > 0 }

    private fun bundles(extras: Bundle, key: String): List<Bundle> =
        extras.getParcelableArrayList(key, Bundle::class.java).orEmpty()

    private fun arrivalTime(notification: Notification, extras: Bundle): Long? {
        val shown =
            extras.getBoolean(Notification.EXTRA_SHOW_WHEN) ||
                extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        val remaining = notification.`when` - System.currentTimeMillis()
        return notification.`when`.takeIf { shown && remaining in MIN_ARRIVAL_MS..MAX_ARRIVAL_MS }
    }

    private fun Icon.load(context: Context): Drawable? {
        if (type == Icon.TYPE_URI || type == Icon.TYPE_URI_ADAPTIVE_BITMAP) return null
        return try {
            loadDrawable(context)
        } catch (_: Exception) {
            null
        }
    }

    private fun samplePixels(drawable: Drawable): IntArray? {
        val copy = drawable.constantState?.newDrawable()?.mutate() ?: return null
        val bitmap = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888)
        return try {
            copy.setBounds(0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            copy.draw(Canvas(bitmap))
            IntArray(SAMPLE_SIZE * SAMPLE_SIZE).also {
                bitmap.getPixels(it, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            }
        } catch (_: Exception) {
            null
        } finally {
            bitmap.recycle()
        }
    }

    private fun isGlyph(drawable: Drawable): Boolean {
        val pixels = samplePixels(drawable) ?: return false
        var transparent = 0
        var opaque = 0
        var red = 0
        var green = 0
        var blue = 0
        for (pixel in pixels) {
            val alpha = Color.alpha(pixel)
            if (alpha < GLYPH_TRANSPARENT_ALPHA) transparent++
            if (alpha <= GLYPH_OPAQUE_ALPHA) continue
            opaque++
            red += Color.red(pixel)
            green += Color.green(pixel)
            blue += Color.blue(pixel)
        }
        if (transparent < pixels.size * GLYPH_MIN_TRANSPARENT || opaque == 0) return false
        red /= opaque
        green /= opaque
        blue /= opaque
        var deviation = 0
        for (pixel in pixels) {
            if (Color.alpha(pixel) <= GLYPH_OPAQUE_ALPHA) continue
            deviation +=
                maxOf(
                    abs(Color.red(pixel) - red),
                    abs(Color.green(pixel) - green),
                    abs(Color.blue(pixel) - blue),
                )
        }
        return deviation < GLYPH_MAX_DEVIATION * opaque
    }

    private fun Bundle.text(key: String): String = getCharSequence(key)?.toString().orEmpty()
}
