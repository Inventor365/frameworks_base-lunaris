/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.clockmaker

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.os.UserHandle

class LiquidGlassWallpaper private constructor(val clear: Bitmap, val frosted: Bitmap) {

    companion object {
        private const val MAX_WIDTH = 1080
        private const val FROST_SCALE = 8
        private const val FROST_RADIUS = 9

        fun load(context: Context, user: Int, width: Int, height: Int): LiquidGlassWallpaper? {
            val scale = minOf(1f, MAX_WIDTH / width.toFloat())
            val userContext = context.createContextAsUser(UserHandle.of(user), 0)
            val source =
                ClockGlassWallpaper.decode(
                    userContext,
                    (width * scale).toInt().coerceAtLeast(1),
                    (height * scale).toInt().coerceAtLeast(1),
                    context.displayId,
                    WallpaperManager.FLAG_LOCK,
                ) ?: return null
            val frosted = frost(source)
            return LiquidGlassWallpaper(upload(source), upload(frosted))
        }

        fun listen(context: Context, listener: Runnable) =
            ClockGlassWallpaper.listen(context, listener)

        fun unlisten(listener: Runnable) = ClockGlassWallpaper.unlisten(listener)

        private fun frost(source: Bitmap): Bitmap {
            val width = (source.width / FROST_SCALE).coerceAtLeast(1)
            val height = (source.height / FROST_SCALE).coerceAtLeast(1)
            val halved =
                Bitmap.createScaledBitmap(
                    source,
                    (source.width / 2).coerceAtLeast(1),
                    (source.height / 2).coerceAtLeast(1),
                    true,
                )
            val small = Bitmap.createScaledBitmap(halved, width, height, true)
            if (halved !== source && halved !== small) halved.recycle()
            val pixels = IntArray(width * height)
            small.getPixels(pixels, 0, width, 0, 0, width, height)
            if (small !== source) small.recycle()
            val blurred = ClockStackBlur.blur(pixels, width, height, FROST_RADIUS)
            return Bitmap.createBitmap(blurred, width, height, Bitmap.Config.ARGB_8888)
        }

        private fun upload(bitmap: Bitmap): Bitmap {
            val hardware = bitmap.copy(Bitmap.Config.HARDWARE, false) ?: return bitmap
            bitmap.recycle()
            return hardware
        }
    }
}
