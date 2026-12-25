/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.lmofreeform

import android.content.Context
import android.graphics.Rect
import android.graphics.RectF
import com.android.wm.shell.common.DisplayLayout
import com.android.wm.shell.common.ShellExecutor

class LmoFreeformPlacementStore(
    private val context: Context,
    private val bgExecutor: ShellExecutor,
) {
    private val preferences by lazy {
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    }

    fun preload() = bgExecutor.execute { preferences.all }

    fun load(request: LaunchRequest, layout: DisplayLayout): RectF? {
        val saved = preferences.getString(key(request, layout), null) ?: return null
        val fractions = saved.split(SEPARATOR).mapNotNull { it.toFloatOrNull() }
        if (fractions.size != 4 || fractions.any { !it.isFinite() }) return null
        val (left, top, right, bottom) = fractions
        if (right <= left || bottom <= top) return null
        val width = layout.width()
        val height = layout.height()
        return RectF(left * width, top * height, right * width, bottom * height)
    }

    fun save(request: LaunchRequest, layout: DisplayLayout, placement: Rect) {
        val width = layout.width().toFloat()
        val height = layout.height().toFloat()
        if (width <= 0f || height <= 0f || placement.isEmpty) return
        val fractions = listOf(
            placement.left / width, placement.top / height,
            placement.right / width, placement.bottom / height
        )
        preferences.edit()
            .putString(key(request, layout), fractions.joinToString(SEPARATOR))
            .apply()
    }

    private fun key(request: LaunchRequest, layout: DisplayLayout): String {
        val orientation = if (layout.width() > layout.height()) "landscape" else "portrait"
        return "${request.userId}/${request.packageName}/$orientation"
    }

    private companion object {
        const val FILE_NAME = "lmo_freeform_placements"
        const val SEPARATOR = ","
    }
}
