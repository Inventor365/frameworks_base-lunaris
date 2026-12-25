/*
 * Copyright (C) 2024-2026 Lunaris-AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockscreenwidgets

import android.appwidget.AppWidgetHostView
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableContainer
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ScaleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.VectorDrawable
import android.view.CrossWindowBlurListeners
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.AnalogClock
import android.widget.ImageView
import android.widget.RemoteViews.RemoteViewOutlineProvider
import android.widget.TextView
import com.android.axion.blur.ui.view.AxViewBackdropBlur
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal class WidgetBackgroundHelper(private val host: AppWidgetHostView) {
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackPath = Path()
    private val targetRect = RectF()
    private val frameBounds = RectF()
    private val panelFrame = RectF()
    private val contentRect = RectF()
    private val imageRect = RectF()
    private val panelRadii = FloatArray(8)

    private var backdropBlur: AxViewBackdropBlur? = null
    private var blurEnabled = false
    private var clearEnabled = false
    private var crossWindowBlurEnabled = false
    private var attached = false
    private var connected = false
    private var blurSource: View? = null
    private var panelTargets: List<View> = emptyList()

    private val active get() = blurEnabled || clearEnabled

    private val crossWindowBlurListener = Consumer<Boolean> { enabled ->
        crossWindowBlurEnabled = enabled
        updateBlurState()
        host.invalidate()
    }

    fun setStyle(blur: Boolean, clearBackground: Boolean) {
        if (blurEnabled == blur && clearEnabled == clearBackground) return
        val restore = active && (blurEnabled != blur || !(blur || clearBackground))
        blurEnabled = blur
        clearEnabled = clearBackground
        if (restore) {
            restoreClearedBackgrounds(host)
            panelTargets = emptyList()
        }
        if (blur) connectBlur() else disconnectBlur()
        refresh()
    }

    fun setBlurSource(source: View?) {
        blurSource = source
        if (!connected) return
        configureSource()
        host.invalidate()
    }

    fun onAttachedToWindow() {
        attached = true
        if (blurEnabled) connectBlur()
        if (active) refresh()
    }

    fun onDetachedFromWindow() {
        attached = false
        disconnectBlur()
        panelTargets = emptyList()
    }

    fun onVisibilityAggregated(isVisible: Boolean) {
        if (!connected) return
        backdropBlur?.onVisibilityAggregated(isVisible)
        if (isVisible) updateBlurState() else backdropBlur?.setEnabled(false)
    }

    fun onConfigurationChanged() {
        if (!blurEnabled) return
        updateTint()
        host.invalidate()
    }

    fun verifyDrawable(who: Drawable): Boolean = backdropBlur?.verifyDrawable(who) == true

    fun onUpdateAppWidget() {
        if (active) refresh()
    }

    fun onLayout() {
        if (!active) return
        applyPass()
        updateBlurState()
        host.invalidate()
    }

    fun draw(canvas: Canvas) {
        if (!blurEnabled || host.width <= 0 || host.height <= 0) return
        val targets = resolveActiveTargets()
        val hardware = canvas.isHardwareAccelerated
        if (hardware) updateBlurState()
        if (targets.isEmpty()) return
        val blur = backdropBlur?.takeIf { hardware && it.isEnabled() }
        computePanelFrame(targets)
        for (i in targets.indices) drawTargetPanel(canvas, targets[i], blur)
    }

    private fun connectBlur() {
        val blur = backdropBlur ?: AxViewBackdropBlur(host).also {
            it.useSystemBlurRadius()
            backdropBlur = it
        }
        updateTint()
        if (!attached || connected) return
        connected = true
        configureSource()
        blur.onAttachedToWindow()
        val listeners = CrossWindowBlurListeners.getInstance()
        crossWindowBlurEnabled = listeners.isCrossWindowBlurEnabled
        listeners.addListener(host.context.mainExecutor, crossWindowBlurListener)
    }

    private fun disconnectBlur() {
        if (!connected) return
        connected = false
        CrossWindowBlurListeners.getInstance().removeListener(crossWindowBlurListener)
        backdropBlur?.setEnabled(false)
        backdropBlur?.onDetachedFromWindow()
    }

    private fun configureSource() {
        val blur = backdropBlur ?: return
        val source = blurSource
        blur.setSourceView(source)
        blur.setPreferSourceBlur(source != null)
        blur.setRequireSourceBlur(source != null)
        blur.setCrossWindowBlurEnabled(source == null)
        if (source != null) blur.refreshSourceBlur()
    }

    private fun refresh() {
        if (active && host.width > 0 && host.height > 0 && !host.isLayoutRequested) applyPass()
        updateBlurState()
        host.invalidate()
    }

    private fun updateTint() {
        val night = host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val color = host.context.getColor(
            if (night) com.android.internal.R.color.system_widget_background_dark
            else com.android.internal.R.color.system_widget_background_light
        )
        backdropBlur?.setOverlayColor(color.withAlpha(TINT_ALPHA))
        fallbackPaint.color = color.withAlpha(FALLBACK_ALPHA)
    }

    private fun updateBlurState() {
        backdropBlur?.setEnabled(
            connected && crossWindowBlurEnabled && panelTargets.isNotEmpty() &&
                host.isShown && host.windowVisibility == View.VISIBLE &&
                host.width > 0 && host.height > 0
        )
    }

    private fun applyPass() {
        val hostArea = contentArea()
        if (hostArea <= 0) return
        val sections = sectionPanels(hostArea)
        clearLargeBackgrounds(hostArea, sections)
        refreshTargets(hostArea, sections)
    }

    private fun refreshTargets(hostArea: Int, sections: List<View>) {
        val next = if (blurEnabled) findPanelTargets(hostArea, sections) else emptyList()
        if (next == panelTargets) return
        panelTargets.forEach { if (it !in next) backdropBlur?.clear(it) }
        panelTargets = next
    }

    private fun resolveActiveTargets(): List<View> {
        if (panelTargets.any { !it.isAttachedToWindow || !it.isInside(host) }) {
            val hostArea = contentArea()
            refreshTargets(hostArea, sectionPanels(hostArea))
        }
        return panelTargets
    }

    private fun drawTargetPanel(canvas: Canvas, target: View, blur: AxViewBackdropBlur?) {
        if (!targetBounds(target, targetRect)) return
        val left = targetRect.left.roundToInt()
        val top = targetRect.top.roundToInt()
        val right = targetRect.right.roundToInt()
        val bottom = targetRect.bottom.roundToInt()
        if (right <= left || bottom <= top) return

        val shape = target.panelShape()
        val isOval = shape?.shape == GradientDrawable.OVAL
        val maxRadius = min(targetRect.width(), targetRect.height()) / 2f
        val ownRadius = when {
            isOval -> maxRadius
            shape != null && shape.cornerRadius > 0f -> shape.cornerRadius
            target.clipToOutline ->
                (target.outlineProvider as? RemoteViewOutlineProvider)?.radius?.takeIf { it > 0f }
            else -> null
        }
        val cornerRadius = min(ownRadius ?: defaultCornerRadius(), maxRadius)
        val cornerRadii = when {
            isOval -> null
            else -> shape?.perCornerRadii(targetRect)
                ?: if (ownRadius == null) {
                    frameRadii(targetRect, cornerRadius) ?: target.joinedRadii(cornerRadius)
                } else {
                    null
                }
        }

        if (blur != null) {
            val drawn = if (cornerRadii != null) {
                blur.draw(canvas, target, left, top, right, bottom, cornerRadii)
            } else {
                blur.draw(canvas, target, left, top, right, bottom, cornerRadius)
            }
            if (drawn) return
        }
        if (cornerRadii != null) {
            fallbackPath.rewind()
            fallbackPath.addRoundRect(targetRect, cornerRadii, Path.Direction.CW)
            canvas.drawPath(fallbackPath, fallbackPaint)
        } else {
            canvas.drawRoundRect(targetRect, cornerRadius, cornerRadius, fallbackPaint)
        }
    }

    private fun defaultCornerRadius(): Float =
        host.resources.getDimension(android.R.dimen.system_app_widget_background_radius)

    private fun clearLargeBackgrounds(hostArea: Int, sections: List<View>) {
        val colors = LinkedHashSet<Int>()
        clearLargeBackgrounds(host, hostArea, colors, sections.toSet())
        if (colors.isNotEmpty()) clearMatchingBackgrounds(host, colors)
    }

    private fun clearLargeBackgrounds(
        group: ViewGroup,
        hostArea: Int,
        colors: MutableSet<Int>,
        sections: Set<View>,
    ) {
        if (group is AdapterView<*>) return
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            val isLargeArea = child.area() >= hostArea * LARGE_BACKGROUND_RATIO
            if (isLargeArea || child in sections) {
                if (blurEnabled && child.hasNonRectangularShape()) {
                    child.restoreBackground()
                } else {
                    child.clearBackground(colors.takeIf { isLargeArea })
                    (child as? ImageView)?.clearShapeImage(colors)
                }
            }
            if (child is ViewGroup) clearLargeBackgrounds(child, hostArea, colors, sections)
        }
    }

    private fun View.clearBackground(colors: MutableSet<Int>?) {
        val drawable = background ?: return
        val filled = drawable.isFilled()
        if (!filled && getTag(R.id.lockscreen_widget_background_alpha) == null) return
        (backgroundTintList?.defaultColor ?: drawable.fillColor())?.let { colors?.add(it) }
        if (!filled) return
        hideBackground(drawable)
        setTag(R.id.lockscreen_widget_background_cleared, true)
    }

    private fun View.hideBackground(drawable: Drawable) {
        if (getTag(R.id.lockscreen_widget_background_alpha) == null) {
            setTag(R.id.lockscreen_widget_background_alpha, drawable.restorableAlpha())
        }
        setBackgroundAlpha(drawable, 0)
    }

    private fun View.setBackgroundAlpha(drawable: Drawable, alpha: Int) {
        val mutated = drawable.mutate()
        mutated.alpha = alpha
        if (mutated !== drawable) background = mutated
    }

    private fun ImageView.clearShapeImage(colors: MutableSet<Int>) {
        val image = drawable ?: return
        if (imageAlpha == 0) return
        if (!isShapeImage() && !(image.isPlainShape() && image.isFilled() && !image.isLevelBased())) return
        (imageTintList?.defaultColor ?: image.fillColor())?.let(colors::add)
        if (getTag(R.id.lockscreen_widget_image_alpha) == null) {
            setTag(R.id.lockscreen_widget_image_alpha, imageAlpha)
        }
        imageAlpha = 0
        setTag(R.id.lockscreen_widget_background_cleared, true)
    }

    private fun clearMatchingBackgrounds(group: ViewGroup, colors: Set<Int>) {
        if (group is AdapterView<*>) return
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is TextView || child is ViewGroup) {
                child.background?.takeIf { it.isFilled() }?.let { drawable ->
                    val color = child.backgroundTintList?.defaultColor ?: drawable.fillColor()
                    if (color != null && colors.any { it.matchesColor(color) }) child.hideBackground(drawable)
                }
            }
            if (child is ViewGroup) clearMatchingBackgrounds(child, colors)
        }
    }

    private fun restoreClearedBackgrounds(group: ViewGroup) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            child.restoreBackground()
            if (child is ViewGroup) restoreClearedBackgrounds(child)
        }
    }

    private fun View.restoreBackground() {
        (getTag(R.id.lockscreen_widget_background_alpha) as? Int)?.let { alpha ->
            background?.let { setBackgroundAlpha(it, alpha) }
            setTag(R.id.lockscreen_widget_background_alpha, null)
        }
        (getTag(R.id.lockscreen_widget_image_alpha) as? Int)?.let { alpha ->
            (this as? ImageView)?.imageAlpha = alpha
            setTag(R.id.lockscreen_widget_image_alpha, null)
        }
        if (getTag(R.id.lockscreen_widget_background_cleared) != null) {
            setTag(R.id.lockscreen_widget_background_cleared, null)
        }
    }

    private fun Int.withAlpha(alpha: Int): Int = (this and 0xFFFFFF) or (alpha shl 24)

    private fun findPanelTargets(hostArea: Int, rawSections: List<View>): List<View> {
        val single = findPanelTarget(hostArea)
        val sections = withoutStacked(rawSections)
        if (sections.isEmpty() || single == null) {
            return sections.ifEmpty { listOfNotNull(single) }
        }
        if (single in sections) return sections
        var sectionAreaSum = 0
        for (i in sections.indices) {
            sectionAreaSum += sections[i].area()
        }
        return if (single.area() > sectionAreaSum) listOf(single) else sections
    }

    private fun findPanelTarget(hostArea: Int): View? {
        if (hostArea <= 0) return null

        var best: View? = null
        var bestArea = 0

        fun visit(group: ViewGroup) {
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue

                val area = child.area()
                if (child.hasPanel() && area >= hostArea * LARGE_BACKGROUND_RATIO && area >= bestArea) {
                    best = child
                    bestArea = area
                }
                if (child is ViewGroup) visit(child)
            }
        }

        visit(host)
        return best
    }

    private fun sectionPanels(hostArea: Int): List<View> {
        if (hostArea <= 0) return emptyList()

        fun visit(group: ViewGroup): List<View>? {
            if (group is AdapterView<*>) return null
            var matches: ArrayList<View>? = null
            var areaSum = 0
            val minWidth = group.width * SECTION_SPAN
            val minHeight = group.height * SECTION_SPAN
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                val area = child.area()
                if (child.visibility == View.VISIBLE &&
                    area > 0 &&
                    (child.width >= minWidth || child.height >= minHeight) &&
                    child.hasPanel()
                ) {
                    if (matches == null) matches = ArrayList(group.childCount)
                    matches.add(child)
                    areaSum += area
                }
            }
            if (matches != null && matches.size >= 2 && areaSum >= hostArea * LARGE_BACKGROUND_RATIO) {
                return matches
            }
            for (i in 0 until group.childCount) {
                (group.getChildAt(i) as? ViewGroup)?.let { child ->
                    visit(child)?.let { return it }
                }
            }
            return null
        }

        return visit(host).orEmpty()
    }

    private fun withoutStacked(sections: List<View>): List<View> {
        if (sections.size < 2) return sections
        val bounds = Array(sections.size) { i -> RectF().also { targetBounds(sections[i], it) } }
        val kept = ArrayList<View>(sections.size)
        for (index in sections.indices) {
            var covered = false
            for (other in bounds.indices) {
                if (other != index &&
                    bounds[other].covers(bounds[index]) &&
                    (other < index || !bounds[index].covers(bounds[other]))
                ) {
                    covered = true
                    break
                }
            }
            if (!covered) kept.add(sections[index])
        }
        return kept
    }

    private fun contentArea(): Int {
        contentRect.setEmpty()
        for (i in 0 until host.childCount) {
            val child = host.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.width == 0 || child.height == 0) continue
            contentRect.union(
                child.left + child.translationX,
                child.top + child.translationY,
                child.right + child.translationX,
                child.bottom + child.translationY,
            )
        }
        if (!contentRect.intersect(0f, 0f, host.width.toFloat(), host.height.toFloat())) {
            return host.width * host.height
        }
        return (contentRect.width() * contentRect.height()).toInt()
    }

    private fun computePanelFrame(targets: List<View>) {
        panelFrame.setEmpty()
        for (i in targets.indices) {
            if (targetBounds(targets[i], frameBounds)) {
                panelFrame.union(frameBounds)
            }
        }
    }

    private fun frameRadii(bounds: RectF, corner: Float): FloatArray? {
        if (panelFrame.isEmpty) return null
        val left = bounds.left - panelFrame.left <= FRAME_EDGE_SLACK
        val top = bounds.top - panelFrame.top <= FRAME_EDGE_SLACK
        val right = panelFrame.right - bounds.right <= FRAME_EDGE_SLACK
        val bottom = panelFrame.bottom - bounds.bottom <= FRAME_EDGE_SLACK
        if (left && top && right && bottom) return null

        panelRadii.fill(if (left && top) corner else 0f, 0, 2)
        panelRadii.fill(if (top && right) corner else 0f, 2, 4)
        panelRadii.fill(if (right && bottom) corner else 0f, 4, 6)
        panelRadii.fill(if (bottom && left) corner else 0f, 6, 8)
        return panelRadii
    }

    private fun View.joinedRadii(corner: Float): FloatArray? {
        val group = parent as? ViewGroup ?: return null
        var joinedLeft = false
        var joinedTop = false
        var joinedRight = false
        var joinedBottom = false
        for (i in 0 until group.childCount) {
            val other = group.getChildAt(i)
            if (other === this || other.visibility != View.VISIBLE || other.width == 0 || other.height == 0) {
                continue
            }
            if (other !is ImageView && !other.hasPanel()) continue
            val rows = other.top < bottom && other.bottom > top
            val columns = other.left < right && other.right > left
            if (rows && abs(other.right - left) <= FRAME_EDGE_SLACK) joinedLeft = true
            if (rows && abs(other.left - right) <= FRAME_EDGE_SLACK) joinedRight = true
            if (columns && abs(other.bottom - top) <= FRAME_EDGE_SLACK) joinedTop = true
            if (columns && abs(other.top - bottom) <= FRAME_EDGE_SLACK) joinedBottom = true
        }
        if (!joinedLeft && !joinedTop && !joinedRight && !joinedBottom) return null

        panelRadii.fill(if (joinedLeft || joinedTop) 0f else corner, 0, 2)
        panelRadii.fill(if (joinedTop || joinedRight) 0f else corner, 2, 4)
        panelRadii.fill(if (joinedRight || joinedBottom) 0f else corner, 4, 6)
        panelRadii.fill(if (joinedBottom || joinedLeft) 0f else corner, 6, 8)
        return panelRadii
    }

    private fun GradientDrawable.perCornerRadii(bounds: RectF): FloatArray? {
        val radii = runCatching { cornerRadii }.getOrNull()?.takeIf { it.size == 8 } ?: return null
        val limit = min(bounds.width(), bounds.height()) / 2f
        for (i in 0 until 8) {
            panelRadii[i] = min(radii[i], limit)
        }
        return panelRadii
    }

    private fun targetBounds(target: View, out: RectF): Boolean {
        var left = 0f
        var top = 0f
        var current: View? = target
        while (current != null && current !== host) {
            val parent = current.parent as? View
            left += current.left + current.translationX - (parent?.scrollX ?: 0)
            top += current.top + current.translationY - (parent?.scrollY ?: 0)
            current = parent
        }
        if (current !== host) return false

        out.set(left, top, left + target.width, top + target.height)
        target.narrowToImage(out)
        return !out.isEmpty
    }

    private fun View.narrowToImage(out: RectF) {
        val imageView = this as? ImageView ?: return
        val image = imageView.drawable ?: return
        if (image.intrinsicWidth <= 0 || image.intrinsicHeight <= 0) return

        imageRect.set(image.bounds)
        imageView.imageMatrix.mapRect(imageRect)
        imageRect.offset(out.left + paddingLeft, out.top + paddingTop)
        if (!imageRect.isEmpty) {
            out.intersect(imageRect)
        }
    }

    private fun View.hasNonRectangularShape(): Boolean {
        if (this is AnalogClock) return true
        if (isShapeImage()) return true
        val bg = background
        if (bg != null && bg.isVectorDrawable()) return true
        if (bg != null && bg.isPlainShape() && !bg.isRoundedRectOrOval()) return true
        if (this is ImageView) {
            val d = drawable
            if (d != null && d.isPlainShape() && !d.isRoundedRectOrOval()) return true
        }
        return false
    }

    private fun View.hasPanel(): Boolean {
        if (blurEnabled && hasNonRectangularShape()) return false
        if (getTag(R.id.lockscreen_widget_background_cleared) == true) return true
        if (isShapeImage()) return true
        if (background?.isFilled() == true) return true
        return this is ImageView &&
            imageAlpha != 0 &&
            drawable?.let { it.isPlainShape() && it.isFilled() && !it.isLevelBased() } == true
    }

    private fun View.isShapeImage(): Boolean {
        if (this !is ImageView) return false
        val group = parent as? ViewGroup ?: return false
        if (group.childCount < 2 || group.getChildAt(0) !== this) return false
        if (drawable?.isLevelBased() == true) return false
        return drawable?.isVectorDrawable() == true
    }

    private fun View.panelShape(): GradientDrawable? =
        (this as? ImageView)?.drawable?.gradientShape() ?: background?.gradientShape()

    private fun View.isInside(ancestor: View): Boolean {
        var current = parent
        while (current is View) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }

    private fun View.area(): Int = width * height

    private fun RectF.covers(other: RectF): Boolean {
        return left - other.left <= FRAME_EDGE_SLACK &&
            top - other.top <= FRAME_EDGE_SLACK &&
            other.right - right <= FRAME_EDGE_SLACK &&
            other.bottom - bottom <= FRAME_EDGE_SLACK
    }

    private fun Int.matchesColor(other: Int): Boolean {
        return abs(Color.red(this) - Color.red(other)) <= COLOR_TOLERANCE &&
            abs(Color.green(this) - Color.green(other)) <= COLOR_TOLERANCE &&
            abs(Color.blue(this) - Color.blue(other)) <= COLOR_TOLERANCE
    }

    private fun Drawable.gradientShape(): GradientDrawable? = when (this) {
        is GradientDrawable -> this
        is DrawableWrapper -> drawable?.gradientShape()
        is DrawableContainer -> current?.gradientShape()
        is LayerDrawable -> {
            var found: GradientDrawable? = null
            for (i in 0 until numberOfLayers) {
                found = layerOrNull(i)?.gradientShape()
                if (found != null) break
            }
            found
        }
        else -> null
    }

    private fun Drawable.fillColor(): Int? = when (this) {
        is ColorDrawable -> color
        is GradientDrawable -> color?.defaultColor ?: colors?.firstOrNull()
        is ShapeDrawable -> paint.color
        is DrawableWrapper -> drawable?.fillColor()
        is DrawableContainer -> current?.fillColor()
        is LayerDrawable -> {
            var found: Int? = null
            for (i in numberOfLayers - 1 downTo 0) {
                found = layerOrNull(i)?.fillColor()
                if (found != null) break
            }
            found
        }
        else -> null
    }

    private fun Drawable.restorableAlpha(): Int = when (this) {
        is ColorDrawable -> 255
        is DrawableWrapper -> drawable?.restorableAlpha() ?: alpha
        is LayerDrawable -> if (numberOfLayers > 0) getDrawable(0)?.restorableAlpha() ?: alpha else alpha
        else -> alpha
    }

    private fun Drawable.isFilled(): Boolean {
        if (alpha == 0) return false
        return when (this) {
            is ColorDrawable -> Color.alpha(color) != 0
            is GradientDrawable -> colors?.any { Color.alpha(it) != 0 }
                ?: color?.let { Color.alpha(it.defaultColor) != 0 || it.isStateful }
                ?: false
            is ShapeDrawable -> Color.alpha(paint.color) != 0 || paint.shader != null
            is DrawableWrapper -> drawable?.isFilled() == true
            is DrawableContainer -> current?.isFilled() == true
            is LayerDrawable -> {
                for (i in 0 until numberOfLayers) {
                    if (layerOrNull(i)?.isFilled() == true) return true
                }
                false
            }
            else -> true
        }
    }

    private fun Drawable.isPlainShape(): Boolean {
        return when (this) {
            is ColorDrawable, is GradientDrawable, is ShapeDrawable -> true
            is DrawableWrapper -> drawable?.isPlainShape() != false
            is DrawableContainer -> current?.isPlainShape() != false
            is LayerDrawable -> {
                for (i in 0 until numberOfLayers) {
                    if (layerOrNull(i)?.isPlainShape() == false) return false
                }
                true
            }
            else -> false
        }
    }

    private fun Drawable.isRoundedRectOrOval(): Boolean {
        return when (this) {
            is ColorDrawable -> true
            is GradientDrawable -> shape == GradientDrawable.RECTANGLE || shape == GradientDrawable.OVAL
            is DrawableWrapper -> drawable?.isRoundedRectOrOval() != false
            is DrawableContainer -> current?.isRoundedRectOrOval() != false
            is LayerDrawable -> {
                for (i in 0 until numberOfLayers) {
                    if (layerOrNull(i)?.isRoundedRectOrOval() == false) return false
                }
                true
            }
            else -> false
        }
    }

    private fun Drawable.isVectorDrawable(): Boolean = when (this) {
        is VectorDrawable -> true
        is DrawableWrapper -> drawable?.isVectorDrawable() == true
        is DrawableContainer -> current?.isVectorDrawable() == true
        else -> false
    }

    private fun Drawable.isLevelBased(): Boolean {
        return when (this) {
            is ClipDrawable, is ScaleDrawable -> true
            is DrawableWrapper -> drawable?.isLevelBased() == true
            is DrawableContainer -> current?.isLevelBased() == true
            is LayerDrawable -> {
                for (i in 0 until numberOfLayers) {
                    if (getDrawable(i)?.isLevelBased() == true) return true
                }
                false
            }
            else -> false
        }
    }

    private fun LayerDrawable.layerOrNull(index: Int): Drawable? =
        if (getId(index) == android.R.id.mask) null else getDrawable(index)

    private companion object {
        const val TINT_ALPHA = 0x66
        const val FALLBACK_ALPHA = 0xCC
        const val LARGE_BACKGROUND_RATIO = 0.5f
        const val SECTION_SPAN = 0.9f
        const val FRAME_EDGE_SLACK = 1f
        const val COLOR_TOLERANCE = 6
    }
}
