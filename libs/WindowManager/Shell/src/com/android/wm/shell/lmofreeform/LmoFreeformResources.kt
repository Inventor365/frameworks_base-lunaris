/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.lmofreeform

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.util.Slog
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

@SuppressLint("DiscouragedApi")
class LmoFreeformResources(context: Context) {

    val packageContext: Context? = runCatching {
        context.createPackageContext(PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
    }.onFailure { Slog.e(TAG, "Could not load freeform resources", it) }.getOrNull()

    fun inflate(name: String): ViewGroup? {
        val ctx = packageContext ?: return null
        val id = ctx.resources.getIdentifier(name, "layout", PACKAGE)
        if (id == 0) {
            Slog.e(TAG, "Missing layout $name")
            return null
        }
        return runCatching {
            LayoutInflater.from(ctx).inflate(id, null, false) as ViewGroup
        }.onFailure { Slog.e(TAG, "Could not inflate $name", it) }.getOrNull()
    }

    fun <T : View> child(layout: ViewGroup, tag: String): T? =
        layout.findViewWithTag<T>(tag).also { if (it == null) Slog.e(TAG, "Missing view $tag") }

    fun dimen(name: String): Int? {
        val res = packageContext?.resources ?: return null
        val id = res.getIdentifier(name, "dimen", PACKAGE)
        return if (id != 0) res.getDimensionPixelSize(id) else null
    }

    fun color(name: String): Int? {
        val ctx = packageContext ?: return null
        val id = ctx.resources.getIdentifier(name, "color", PACKAGE)
        return if (id != 0) runCatching { ctx.getColor(id) }.getOrNull() else null
    }

    fun drawable(name: String): Drawable? {
        val ctx = packageContext ?: return null
        val id = ctx.resources.getIdentifier(name, "drawable", PACKAGE)
        return if (id != 0) runCatching { ctx.getDrawable(id) }.getOrNull() else null
    }

    fun menu(name: String): Int =
        packageContext?.resources?.getIdentifier(name, "menu", PACKAGE) ?: 0

    companion object {
        private const val TAG = "LmoFreeform"
        const val PACKAGE = "com.libremobileos.freeform"
    }
}
