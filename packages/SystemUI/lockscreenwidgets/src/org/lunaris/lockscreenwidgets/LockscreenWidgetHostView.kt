/*
 * Copyright (C) 2026 Lunaris-AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockscreenwidgets

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.RemoteViews

open class LockscreenWidgetHostView(context: Context, handler: RemoteViews.InteractionHandler) :
    AppWidgetHostView(context, handler) {
    private val helper: WidgetBackgroundHelper? = WidgetBackgroundHelper(this)

    fun setBackgroundStyle(blur: Boolean, clearBackground: Boolean) {
        helper?.setStyle(blur, clearBackground)
    }

    fun setBlurSource(source: View?) {
        helper?.setBlurSource(source)
    }

    override fun updateAppWidget(remoteViews: RemoteViews?) {
        super.updateAppWidget(remoteViews)
        helper?.onUpdateAppWidget()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        helper?.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        helper?.onDetachedFromWindow()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        helper?.onVisibilityAggregated(isVisible)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        helper?.onConfigurationChanged()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        helper?.onLayout()
    }

    override fun dispatchDraw(canvas: Canvas) {
        helper?.draw(canvas)
        super.dispatchDraw(canvas)
    }

    override fun verifyDrawable(who: Drawable): Boolean =
        super.verifyDrawable(who) || helper?.verifyDrawable(who) == true
}
