/*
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

package com.android.systemui.keyguard.ui.view.layout.sections

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import com.android.systemui.plugins.keyguard.ui.clocks.ClockViewIds
import com.android.systemui.res.R
import com.android.systemui.shared.R as SharedR
import com.android.systemui.statusbar.notification.stack.LockscreenStackPresentation

internal class LockscreenStackControls(private val context: Context) {
    private var root: ConstraintLayout? = null
    private var label: TextView? = null
    private var catchers = emptyList<View>()
    private var clockViews = emptyList<View>()
    private var shortcutViews = emptyList<View>()
    private val listener =
        LockscreenStackPresentation.Listener { clockFade, controlsFade ->
            applyClockFade(clockFade)
            applyControlsFade(controlsFade)
        }

    fun addViews(constraintLayout: ConstraintLayout) {
        CATCHER_TARGETS.keys.forEach { id ->
            constraintLayout.findViewById<View>(id)?.let(constraintLayout::removeView)
        }
        constraintLayout.findViewById<View>(LABEL_ID)?.let(constraintLayout::removeView)
        val collapse =
            View.OnClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                LockscreenStackPresentation.collapseAction?.run()
            }
        catchers =
            CATCHER_TARGETS.keys.map { catcherId ->
                View(context).apply {
                    id = catcherId
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    isSoundEffectsEnabled = false
                    elevation = CONTROLS_ELEVATION_DP * density
                    outlineProvider = null
                    visibility = View.INVISIBLE
                    setOnClickListener(collapse)
                }
            }
        label =
            TextView(context).apply {
                id = LABEL_ID
                text = context.getString(R.string.lockscreen_notification_stack_show_less)
                textSize = LABEL_TEXT_SP
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(Color.WHITE)
                val horizontal = (LABEL_PADDING_DP * density).toInt()
                setPadding(horizontal, 0, horizontal, 0)
                background = labelBackground()
                elevation = CONTROLS_ELEVATION_DP * density
                outlineProvider = null
                visibility = View.INVISIBLE
                setOnClickListener(collapse)
            }
        catchers.forEach { constraintLayout.addView(it) }
        constraintLayout.addView(label)
        root = constraintLayout
    }

    fun bind() {
        LockscreenStackPresentation.addListener(listener)
    }

    fun applyConstraints(constraintSet: ConstraintSet, lowUdfps: Boolean) {
        constraintSet.apply {
            CATCHER_TARGETS.forEach { (catcherId, targetId) ->
                constrainWidth(catcherId, ConstraintSet.MATCH_CONSTRAINT)
                constrainHeight(catcherId, ConstraintSet.MATCH_CONSTRAINT)
                connect(catcherId, ConstraintSet.TOP, targetId, ConstraintSet.TOP)
                connect(catcherId, ConstraintSet.BOTTOM, targetId, ConstraintSet.BOTTOM)
                connect(catcherId, ConstraintSet.START, targetId, ConstraintSet.START)
                connect(catcherId, ConstraintSet.END, targetId, ConstraintSet.END)
                setVisibilityMode(catcherId, ConstraintSet.VISIBILITY_MODE_IGNORE)
            }
            constrainWidth(LABEL_ID, ViewGroup.LayoutParams.WRAP_CONTENT)
            constrainHeight(LABEL_ID, (LABEL_HEIGHT_DP * density).toInt())
            connect(LABEL_ID, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            connect(LABEL_ID, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            if (lowUdfps) {
                clear(LABEL_ID, ConstraintSet.TOP)
                connect(
                    LABEL_ID,
                    ConstraintSet.BOTTOM,
                    R.id.device_entry_icon_view,
                    ConstraintSet.TOP,
                    (LABEL_MARGIN_DP * density).toInt(),
                )
            } else {
                connect(LABEL_ID, ConstraintSet.TOP, R.id.start_button, ConstraintSet.TOP)
                connect(LABEL_ID, ConstraintSet.BOTTOM, R.id.start_button, ConstraintSet.BOTTOM)
            }
            setVisibilityMode(LABEL_ID, ConstraintSet.VISIBILITY_MODE_IGNORE)
        }
    }

    fun removeViews(constraintLayout: ConstraintLayout) {
        LockscreenStackPresentation.removeListener(listener)
        applyClockFade(0f)
        applyControlsFade(0f)
        catchers.forEach { constraintLayout.removeView(it) }
        label?.let(constraintLayout::removeView)
        catchers = emptyList()
        label = null
        root = null
    }

    private fun applyClockFade(fade: Float) {
        clockViews = fadeViews(clockViews, CLOCK_VIEW_IDS, fade)
    }

    private fun applyControlsFade(fade: Float) {
        shortcutViews = fadeViews(shortcutViews, SHORTCUT_VIEW_IDS, fade)
        val catcherVisibility = if (fade >= INTERACTIVE_FADE) View.VISIBLE else View.INVISIBLE
        catchers.forEach { it.visibility = catcherVisibility }
        label?.apply {
            visibility = if (fade > 0f) View.VISIBLE else View.INVISIBLE
            alpha = ((fade - LABEL_FADE_START) / (1f - LABEL_FADE_START)).coerceIn(0f, 1f)
            isClickable = fade >= INTERACTIVE_FADE
        }
    }

    private fun fadeViews(current: List<View>, ids: IntArray, fade: Float): List<View> {
        val views =
            if (fade > 0f && (current.isEmpty() || current.any { !it.isAttachedToWindow })) {
                current.forEach { it.transitionAlpha = 1f }
                resolveViews(ids)
            } else {
                current
            }
        views.forEach { it.transitionAlpha = 1f - fade }
        return if (fade > 0f) views else emptyList()
    }

    private fun resolveViews(ids: IntArray): List<View> {
        val views = ids.toList().mapNotNull { root?.findViewById<View>(it) }.distinct()
        return views.filter { view ->
            generateSequence(view.parent) { it.parent }.none { parent ->
                views.any { it === parent }
            }
        }
    }

    private fun labelBackground(): RippleDrawable {
        val shape =
            GradientDrawable().apply {
                cornerRadius = LABEL_HEIGHT_DP * density / 2f
                setColor(LABEL_COLOR)
            }
        return RippleDrawable(ColorStateList.valueOf(LABEL_RIPPLE), shape, null)
    }

    private val density: Float
        get() = context.resources.displayMetrics.density

    private companion object {
        val CATCHER_TARGETS =
            mapOf(
                R.id.lockscreen_stack_start_area to R.id.start_button,
                R.id.lockscreen_stack_end_area to R.id.end_button,
                R.id.lockscreen_stack_pill_area to R.id.ax_dynamic_bar_keyguard_chip,
            )
        val LABEL_ID = R.id.lockscreen_stack_show_less
        const val LABEL_HEIGHT_DP = 42f
        const val LABEL_PADDING_DP = 20f
        const val LABEL_MARGIN_DP = 12f
        const val LABEL_TEXT_SP = 14f
        const val LABEL_FADE_START = 0.35f
        const val INTERACTIVE_FADE = 0.5f
        const val CONTROLS_ELEVATION_DP = 2f
        const val LABEL_COLOR = 0x40FFFFFF
        const val LABEL_RIPPLE = 0x33FFFFFF
        val SHORTCUT_VIEW_IDS =
            intArrayOf(
                R.id.start_button,
                R.id.end_button,
                R.id.keyguard_indication_area,
                R.id.ax_dynamic_bar_keyguard_chip,
            )
        val CLOCK_VIEW_IDS =
            intArrayOf(
                R.id.clock_ls,
                R.id.dynamic_clock_ls,
                R.id.lockscreen_clock_view,
                R.id.lockscreen_clock_view_large,
                ClockViewIds.LOCKSCREEN_CLOCK_VIEW_SMALL,
                ClockViewIds.LOCKSCREEN_CLOCK_VIEW_LARGE,
                R.id.keyguard_slice_view,
                R.id.keyguard_weather,
                R.id.default_weather_image,
                R.id.default_weather_text,
                R.id.keyguard_info_widgets,
                R.id.keyguard_independent_info_widgets,
                R.id.keyguard_widgets,
                R.id.music_clock,
                SharedR.id.bc_smartspace_view,
                SharedR.id.date_smartspace_view,
                SharedR.id.weather_smartspace_view,
                SharedR.id.date_smartspace_view_large,
                SharedR.id.weather_smartspace_view_large,
            )
    }
}
