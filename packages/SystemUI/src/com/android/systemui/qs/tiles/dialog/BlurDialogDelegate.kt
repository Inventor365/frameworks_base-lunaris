/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.tiles.dialog

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemProperties
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.res.R
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.phone.SystemUIDialog
import com.android.systemui.util.settings.GlobalSettings
import com.android.systemui.util.settings.SecureSettings
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlin.math.roundToInt

class BlurDialogDelegate
@Inject
constructor(
    private val context: Context,
    private val systemUIDialogFactory: SystemUIDialog.Factory,
    @Background private val backgroundExecutor: Executor,
    private val globalSettings: GlobalSettings,
    private val secureSettings: SecureSettings,
    private val userTracker: UserTracker,
) : SystemUIDialog.Delegate {

    companion object {
        const val BLUR_RADIUS = "system_blur_radius"
        const val DEFAULT_BLUR_RADIUS = 34f
        const val MAX_BLUR_RADIUS = 150f
        private const val DISABLED_ALPHA = 0.38f
        private const val DISABLED_TRACK_ALPHA = 0.12f

        fun blurDisabledDefault(): Int =
            if (SystemProperties.getBoolean("ro.custom.blur.enable", false)) 0 else 1

        fun readBlurRadius(secureSettings: SecureSettings, userId: Int): Float {
            val radius = secureSettings.getFloatForUser(BLUR_RADIUS, DEFAULT_BLUR_RADIUS, userId)
            return if (radius.isFinite()) radius.coerceIn(0f, MAX_BLUR_RADIUS)
            else DEFAULT_BLUR_RADIUS
        }

        fun blurPercent(radius: Float): Int = (radius / MAX_BLUR_RADIUS * 100).roundToInt()
    }

    private lateinit var slider: Slider
    private lateinit var valueView: TextView
    private var lastPercent = -1
    private var tracking = false

    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val tickHaptic: VibrationEffect = VibrationEffect.get(VibrationEffect.EFFECT_TICK)

    override fun createDialog(): SystemUIDialog = systemUIDialogFactory.create(this)

    private fun isBlurEnabled(): Boolean =
        globalSettings.getInt(Settings.Global.DISABLE_WINDOW_BLURS, blurDisabledDefault()) == 0

    private fun toggleLabel(enabled: Boolean): Int =
        if (enabled) R.string.quick_settings_blur_turn_off else R.string.quick_settings_blur_turn_on

    override fun beforeCreate(dialog: SystemUIDialog, savedInstanceState: Bundle?) {
        val ctx = dialog.context
        dialog.setTitle(R.string.quick_settings_blur_strength_title)

        valueView =
            TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(
                    stateColors(
                        ctx,
                        ctx.getColor(com.android.internal.R.color.materialColorPrimary),
                        DISABLED_ALPHA,
                    )
                )
                gravity = Gravity.END
            }
        slider =
            Slider(
                ContextThemeWrapper(
                    ctx,
                    com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight,
                )
            )
        applyExpressiveStyle(ctx, slider)

        val container = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        container.addView(
            valueView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        container.addView(
            slider,
            LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                .apply { topMargin = dp(ctx, 8f) },
        )
        dialog.setView(container)

        dialog.setPositiveButton(R.string.quick_settings_done, null, true)
        dialog.setNegativeButton(
            R.string.quick_settings_blur_reset,
            { _, _ ->
                slider.value = DEFAULT_BLUR_RADIUS
                lastPercent = blurPercent(DEFAULT_BLUR_RADIUS)
                updateValueText(ctx, DEFAULT_BLUR_RADIUS)
                writeBlurRadius(DEFAULT_BLUR_RADIUS)
            },
            false,
        )
        dialog.setNeutralButton(
            toggleLabel(isBlurEnabled()),
            { _, _ ->
                val enable = !slider.isEnabled
                setControlsEnabled(dialog, enable)
                dialog.getButton(SystemUIDialog.BUTTON_NEUTRAL)?.text =
                    ctx.getString(toggleLabel(enable))
                backgroundExecutor.execute {
                    globalSettings.putInt(
                        Settings.Global.DISABLE_WINDOW_BLURS,
                        if (enable) 0 else 1,
                    )
                }
            },
            false,
        )
    }

    override fun onCreate(dialog: SystemUIDialog, savedInstanceState: Bundle?) {
        val ctx = dialog.context
        val radius = readBlurRadius(secureSettings, userTracker.userId)

        slider.valueFrom = 0f
        slider.valueTo = MAX_BLUR_RADIUS
        slider.value = radius
        setControlsEnabled(dialog, isBlurEnabled())
        updateValueText(ctx, radius)
        lastPercent = blurPercent(radius)

        slider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val percent = blurPercent(value)
            if (percent != lastPercent) {
                lastPercent = percent
                vibrator?.vibrate(tickHaptic)
            }
            updateValueText(ctx, value)
            if (!tracking) writeBlurRadius(value)
        }
        slider.addOnSliderTouchListener(
            object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {
                    tracking = true
                }

                override fun onStopTrackingTouch(slider: Slider) {
                    tracking = false
                    writeBlurRadius(slider.value)
                }
            }
        )
    }

    private fun writeBlurRadius(radius: Float) {
        val userId = userTracker.userId
        backgroundExecutor.execute { secureSettings.putFloatForUser(BLUR_RADIUS, radius, userId) }
    }

    private fun setControlsEnabled(dialog: SystemUIDialog, enabled: Boolean) {
        slider.isEnabled = enabled
        valueView.isEnabled = enabled
        dialog.getButton(SystemUIDialog.BUTTON_NEGATIVE)?.isEnabled = enabled
    }

    private fun updateValueText(ctx: Context, radius: Float) {
        valueView.text =
            ctx.getString(R.string.quick_settings_blur_strength_value, blurPercent(radius))
    }

    private fun dp(ctx: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics)
            .roundToInt()

    private fun stateColors(ctx: Context, enabledColor: Int, disabledAlpha: Float): ColorStateList {
        val onSurface = ctx.getColor(com.android.internal.R.color.materialColorOnSurface)
        val disabled =
            Color.argb(
                (Color.alpha(onSurface) * disabledAlpha).roundToInt(),
                Color.red(onSurface),
                Color.green(onSurface),
                Color.blue(onSurface),
            )
        return ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(disabled, enabledColor),
        )
    }

    private fun applyExpressiveStyle(ctx: Context, slider: Slider) {
        val active =
            stateColors(
                ctx,
                ctx.getColor(com.android.internal.R.color.materialColorPrimary),
                DISABLED_ALPHA,
            )
        val inactive =
            stateColors(
                ctx,
                ctx.getColor(com.android.internal.R.color.materialColorSecondaryContainer),
                DISABLED_TRACK_ALPHA,
            )
        slider.setLabelBehavior(LabelFormatter.LABEL_GONE)
        slider.setTrackHeight(dp(ctx, 16f))
        slider.setTrackInsideCornerSize(dp(ctx, 2f))
        slider.setTrackStopIndicatorSize(dp(ctx, 4f))
        slider.setThumbWidth(dp(ctx, 4f))
        slider.setThumbHeight(dp(ctx, 44f))
        slider.setThumbElevation(0f)
        slider.setThumbStrokeWidth(0f)
        slider.setThumbTrackGapSize(dp(ctx, 6f))
        slider.setTickActiveRadius(dp(ctx, 2f))
        slider.setTickInactiveRadius(dp(ctx, 2f))
        slider.setTrackActiveTintList(active)
        slider.setTrackInactiveTintList(inactive)
        slider.setThumbTintList(active)
        slider.setTickActiveTintList(inactive)
        slider.setTickInactiveTintList(active)
        slider.setHaloTintList(ColorStateList.valueOf(Color.TRANSPARENT))
    }
}
