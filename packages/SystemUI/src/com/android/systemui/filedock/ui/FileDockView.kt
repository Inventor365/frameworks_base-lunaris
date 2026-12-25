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

package com.android.systemui.filedock.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.Formatter
import android.util.TypedValue
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.android.systemui.filedock.data.FileDockItem
import com.android.systemui.filedock.domain.FileDockSettings.AutoDim
import com.android.systemui.res.R
import kotlin.math.abs

/**
 * Root view of the File Dock window. It shows one of three faces depending on [Mode]: a thin
 * handle on the screen edge, a drop target while something is being dragged, or the item panel.
 */
@SuppressLint("ViewConstructor")
class FileDockView(
    context: Context,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    private companion object {
        const val MAX_TITLE_CHARS = 300
        const val ENTER_DURATION_MS = 180L
        const val DIM_DURATION_MS = 400L
        const val WAKE_DURATION_MS = 200L
    }

    enum class Mode { COLLAPSED, DROP_TARGET, EXPANDED }

    interface Callbacks {
        fun onRequestMode(mode: Mode)
        fun onHandleDragged(deltaY: Float)
        fun onHandleDragFinished()
        fun onDrop(event: DragEvent)
        fun onPasteClipboard()
        fun onClearAll()
        fun onItemClicked(item: FileDockItem)
        fun onItemDragRequested(item: FileDockItem, source: View)
        fun onItemRemoved(item: FileDockItem)
        fun loadThumbnail(item: FileDockItem, onLoaded: (Bitmap?) -> Unit)
        /** Whether a drag that just started was begun by the dock itself. */
        fun isOwnDrag(event: DragEvent): Boolean
    }

    var mode = Mode.COLLAPSED
        private set
    private var isRightSide = true
    private var items: List<FileDockItem> = emptyList()
    private var boundItems: List<FileDockItem>? = null

    var autoDim: AutoDim? = null
        set(value) {
            if (field == value) return
            field = value
            wakeHandle()
        }
    private var handleTouched = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val colorSurface = color(com.android.internal.R.color.materialColorSurfaceContainer)
    private val colorSurfaceHigh =
        color(com.android.internal.R.color.materialColorSurfaceContainerHighest)
    private val colorOnSurface = color(com.android.internal.R.color.materialColorOnSurface)
    private val colorOnSurfaceVariant =
        color(com.android.internal.R.color.materialColorOnSurfaceVariant)
    private val colorPrimary = color(com.android.internal.R.color.materialColorPrimary)
    private val colorOnPrimary = color(com.android.internal.R.color.materialColorOnPrimary)
    private val colorPrimaryContainer =
        color(com.android.internal.R.color.materialColorPrimaryContainer)
    private val colorOnPrimaryContainer =
        color(com.android.internal.R.color.materialColorOnPrimaryContainer)

    private val handlePill = View(context)
    private val dimRunnable = Runnable {
        autoDim?.let { handlePill.animate().alpha(it.alpha).setDuration(DIM_DURATION_MS).start() }
    }
    private val handleContainer = FrameLayout(context)
    private val dropTarget = LinearLayout(context)
    private val dropTargetBackground = roundedBackground(colorPrimaryContainer, dp(24f))
    private val dropIcon = icon(R.drawable.ic_file_dock_drop, colorOnPrimaryContainer, 32f)
    private val dropText = text(R.string.file_dock_drop_here, colorOnPrimaryContainer, 13f)
    private val panel = LinearLayout(context)
    private val countView = TextView(context)
    private val itemList = LinearLayout(context)
    private val emptyView = TextView(context)
    private val hintView = TextView(context)
    private val clearButton =
        iconButton(R.drawable.ic_file_dock_clear_all, R.string.file_dock_clear_all) {
            callbacks.onClearAll()
        }

    init {
        buildHandle()
        buildDropTarget()
        buildPanel()
        setOnDragListener { _, event -> handleDragEvent(event) }
        applyMode()
    }

    fun setSide(rightSide: Boolean) {
        if (isRightSide == rightSide) return
        isRightSide = rightSide
        val pillParams = handlePill.layoutParams as LayoutParams
        pillParams.gravity = Gravity.CENTER_VERTICAL or
            if (rightSide) Gravity.RIGHT else Gravity.LEFT
        handlePill.layoutParams = pillParams
    }

    fun setMode(newMode: Mode) {
        if (mode == newMode) return
        mode = newMode
        applyMode()
    }

    fun bindItems(newItems: List<FileDockItem>) {
        items = newItems
        countView.text = if (items.isEmpty()) "" else items.size.toString()
        if (mode == Mode.EXPANDED) bindRows()
        emptyView.visibility = if (items.isEmpty()) VISIBLE else GONE
        hintView.visibility = if (items.isEmpty()) GONE else VISIBLE
        clearButton.visibility = if (items.isEmpty()) GONE else VISIBLE
        wakeHandle()
    }

    fun measureHeight(width: Int, maxHeight: Int): Int {
        measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST),
        )
        return measuredHeight
    }

    private fun bindRows() {
        if (boundItems === items) return
        boundItems = items
        itemList.removeAllViews()
        items.forEach { itemList.addView(buildRow(it)) }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) {
            handleContainer.systemGestureExclusionRects =
                listOf(Rect(0, 0, handleContainer.width, handleContainer.height))
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(dimRunnable)
        handlePill.animate().cancel()
    }

    private fun applyMode() {
        wakeHandle()
        if (mode == Mode.EXPANDED) bindRows()
        handleContainer.visibility = if (mode == Mode.COLLAPSED) VISIBLE else GONE
        dropTarget.visibility = if (mode == Mode.DROP_TARGET) VISIBLE else GONE
        panel.visibility = if (mode == Mode.EXPANDED) VISIBLE else GONE
        setDropHighlight(false)
        when (mode) {
            Mode.COLLAPSED -> Unit
            Mode.DROP_TARGET -> animateIn(dropTarget)
            Mode.EXPANDED -> animateIn(panel)
        }
    }

    private fun animateIn(view: View) {
        view.animate().cancel()
        view.alpha = 0f
        view.translationX = if (isRightSide) dp(24f) else -dp(24f)
        view.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(ENTER_DURATION_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    // region Handle

    private fun wakeHandle() {
        removeCallbacks(dimRunnable)
        handlePill.animate().cancel()
        val alpha = if (items.isEmpty()) 0.55f else 0.9f
        if (!isAttachedToWindow) {
            handlePill.alpha = alpha
        } else if (handlePill.alpha != alpha) {
            handlePill.animate().alpha(alpha).setDuration(WAKE_DURATION_MS).start()
        }
        val dim = autoDim ?: return
        if (mode == Mode.COLLAPSED && !handleTouched) postDelayed(dimRunnable, dim.delayMs)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildHandle() {
        handlePill.background = roundedBackground(colorPrimary, dp(3f))
        handleContainer.addView(
            handlePill,
            LayoutParams(dp(5f).toInt(), dp(64f).toInt(), Gravity.CENTER_VERTICAL or Gravity.RIGHT)
                .apply { leftMargin = dp(4f).toInt(); rightMargin = dp(4f).toInt() },
        )
        handleContainer.contentDescription = context.getString(R.string.file_dock_handle_description)
        handleContainer.isClickable = true
        handleContainer.setOnClickListener { callbacks.onRequestMode(Mode.EXPANDED) }

        var downX = 0f
        var downY = 0f
        var lastY = 0f
        var movingHandle = false
        var swipedOpen = false
        handleContainer.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handleTouched = true
                    wakeHandle()
                    downX = event.rawX
                    downY = event.rawY
                    lastY = event.rawY
                    movingHandle = false
                    swipedOpen = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (swipedOpen) return@setOnTouchListener true
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val inward = if (isRightSide) -dx else dx
                    if (!movingHandle && inward > touchSlop && inward > abs(dy)) {
                        swipedOpen = true
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        callbacks.onRequestMode(Mode.EXPANDED)
                        return@setOnTouchListener true
                    }
                    if (!movingHandle && abs(dy) > touchSlop) movingHandle = true
                    if (movingHandle) {
                        callbacks.onHandleDragged(event.rawY - lastY)
                        lastY = event.rawY
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (movingHandle) callbacks.onHandleDragFinished()
                    else if (!swipedOpen) v.performClick()
                    handleTouched = false
                    wakeHandle()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (movingHandle) callbacks.onHandleDragFinished()
                    handleTouched = false
                    wakeHandle()
                    true
                }
                else -> false
            }
        }
        addView(handleContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    // endregion

    // region Drop target

    private fun buildDropTarget() {
        dropTarget.orientation = LinearLayout.VERTICAL
        dropTarget.gravity = Gravity.CENTER
        dropTarget.background = dropTargetBackground
        dropTarget.elevation = dp(3f)
        val pad = dp(12f).toInt()
        dropTarget.setPadding(pad, pad, pad, pad)

        dropTarget.addView(
            dropIcon,
            LinearLayout.LayoutParams(dp(32f).toInt(), dp(32f).toInt()),
        )
        dropTarget.addView(
            dropText.apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8f).toInt(), 0, 0)
            },
        )
        val margin = dp(8f).toInt()
        addView(dropTarget, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            setMargins(margin, margin, margin, margin)
        })
    }

    private fun setDropHighlight(highlight: Boolean) {
        dropTargetBackground.setColor(if (highlight) colorPrimary else colorPrimaryContainer)
        val contentColor = if (highlight) colorOnPrimary else colorOnPrimaryContainer
        dropIcon.imageTintList = ColorStateList.valueOf(contentColor)
        dropText.setTextColor(contentColor)
        dropTarget.scaleX = if (highlight) 1.05f else 1f
        dropTarget.scaleY = if (highlight) 1.05f else 1f
        panel.alpha = if (highlight) 0.85f else 1f
    }

    private fun handleDragEvent(event: DragEvent): Boolean {
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                if (callbacks.isOwnDrag(event)) return false
                if (mode == Mode.COLLAPSED) callbacks.onRequestMode(Mode.DROP_TARGET)
                return true
            }
            DragEvent.ACTION_DRAG_ENTERED -> {
                performHapticFeedback(HapticFeedbackConstants.DRAG_START)
                setDropHighlight(true)
            }
            DragEvent.ACTION_DRAG_EXITED -> setDropHighlight(false)
            DragEvent.ACTION_DROP -> {
                setDropHighlight(false)
                callbacks.onDrop(event)
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                setDropHighlight(false)
                if (mode == Mode.DROP_TARGET) callbacks.onRequestMode(Mode.COLLAPSED)
            }
        }
        return true
    }

    // endregion

    // region Panel

    private fun buildPanel() {
        panel.orientation = LinearLayout.VERTICAL
        panel.background = roundedBackground(colorSurface, dp(28f))
        panel.elevation = dp(3f)
        panel.clipToOutline = true
        val pad = dp(12f).toInt()
        panel.setPadding(pad, pad, pad, pad)

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(4f).toInt(), 0, 0, 0)
        }
        header.addView(
            text(R.string.file_dock_title, colorOnSurface, 18f),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        countView.setTextColor(colorOnSurfaceVariant)
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        countView.setPaddingRelative(dp(8f).toInt(), 0, 0, 0)
        header.addView(countView, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton(R.drawable.ic_file_dock_paste, R.string.file_dock_paste) {
            callbacks.onPasteClipboard()
        })
        header.addView(clearButton)
        header.addView(iconButton(R.drawable.ic_file_dock_close, R.string.file_dock_close) {
            callbacks.onRequestMode(Mode.COLLAPSED)
        })
        panel.addView(header)

        emptyView.setText(R.string.file_dock_empty)
        emptyView.setTextColor(colorOnSurfaceVariant)
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        emptyView.gravity = Gravity.CENTER
        emptyView.setPadding(pad, dp(24f).toInt(), pad, dp(24f).toInt())
        panel.addView(emptyView)

        itemList.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(itemList)
        }
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(8f).toInt()
        })

        hintView.setText(R.string.file_dock_hint)
        hintView.setTextColor(colorOnSurfaceVariant)
        hintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        hintView.gravity = Gravity.CENTER
        hintView.setPadding(0, dp(4f).toInt(), 0, 0)
        panel.addView(hintView)

        val margin = dp(8f).toInt()
        addView(panel, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            setMargins(margin, margin, margin, margin)
        })
    }

    private fun buildRow(item: FileDockItem): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(colorSurfaceHigh, dp(16f))
            val pad = dp(8f).toInt()
            setPaddingRelative(pad, pad, 0, pad)
            clipToOutline = true
            foreground = themeDrawable(android.R.attr.selectableItemBackground)
            isClickable = true
            isLongClickable = true
            setOnClickListener { callbacks.onItemClicked(item) }
            setOnLongClickListener {
                callbacks.onItemDragRequested(item, it)
                true
            }
        }

        val thumbSize = dp(44f).toInt()
        val thumb = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = roundedBackground(colorPrimaryContainer, dp(12f))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(12f))
                }
            }
            clipToOutline = true
            setImageResource(
                if (item.kind == FileDockItem.Kind.TEXT) R.drawable.ic_file_dock_text
                else R.drawable.ic_file_dock_file
            )
            imageTintList = ColorStateList.valueOf(colorOnPrimaryContainer)
        }
        if (item.kind == FileDockItem.Kind.IMAGE) {
            callbacks.loadThumbnail(item) { bitmap ->
                if (bitmap != null) {
                    thumb.imageTintList = null
                    thumb.scaleType = ImageView.ScaleType.CENTER_CROP
                    thumb.setImageBitmap(bitmap)
                }
            }
        }
        row.addView(thumb, LinearLayout.LayoutParams(thumbSize, thumbSize))

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(12f).toInt(), 0, dp(4f).toInt(), 0)
        }
        val title = TextView(context).apply {
            setTextColor(colorOnSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            text = if (item.kind == FileDockItem.Kind.TEXT) item.text?.trim()?.take(MAX_TITLE_CHARS)
                else item.fileName
        }
        val subtitle = TextView(context).apply {
            setTextColor(colorOnSurfaceVariant)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            text = if (item.kind == FileDockItem.Kind.TEXT) {
                context.getString(R.string.file_dock_text_item)
            } else {
                Formatter.formatShortFileSize(context, item.size)
            }
        }
        texts.addView(title)
        texts.addView(subtitle)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        row.addView(iconButton(R.drawable.ic_file_dock_close, R.string.file_dock_remove) {
            callbacks.onItemRemoved(item)
        })

        return row.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
        }
    }

    // endregion

    private fun iconButton(iconRes: Int, descriptionRes: Int, onClick: () -> Unit): ImageView =
        icon(iconRes, colorOnSurfaceVariant, 20f).apply {
            val size = dp(40f).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = context.getString(descriptionRes)
            background = themeDrawable(android.R.attr.selectableItemBackgroundBorderless)
            setOnClickListener { onClick() }
        }

    private fun themeDrawable(attr: Int): Drawable? {
        val outValue = TypedValue()
        context.theme.resolveAttribute(attr, outValue, true)
        return if (outValue.resourceId != 0) context.getDrawable(outValue.resourceId) else null
    }

    private fun icon(iconRes: Int, tint: Int, sizeDp: Float): ImageView =
        ImageView(context).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(tint)
            maxWidth = dp(sizeDp).toInt()
            maxHeight = dp(sizeDp).toInt()
            adjustViewBounds = true
        }

    private fun text(textRes: Int, color: Int, sizeSp: Float): TextView =
        TextView(context).apply {
            setText(textRes)
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        }

    private fun roundedBackground(color: Int, radius: Float) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun color(res: Int): Int = context.getColor(res)

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
}
