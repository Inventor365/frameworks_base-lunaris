/*
 * Copyright (C) 2014 The Android Open Source Project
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

package com.android.systemui.statusbar.notification.footer.ui.view;

import static android.graphics.PorterDuff.Mode.SRC_ATOP;

import static com.android.systemui.Flags.notificationFooterBackgroundTintOptimization;
import static com.android.systemui.Flags.notificationShadeBlur;
import static com.android.systemui.util.ColorUtilKt.hexColorString;

import android.annotation.ColorInt;
import android.annotation.DrawableRes;
import android.annotation.StringRes;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.AttributeSet;
import android.util.IndentingPrintWriter;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.app.animation.Interpolators;

import com.android.internal.graphics.ColorUtils;
import com.android.systemui.common.shared.colors.SurfaceEffectColors;
import com.android.systemui.common.ui.drawable.CosTileBorderDrawable;
import com.android.systemui.qs.flags.MistQsMode;
import com.android.systemui.qs.flags.QsCosTileBackground;
import com.android.systemui.qs.panels.shared.model.LunarisQsRimSettings;
import com.android.systemui.qs.panels.ui.compose.LunarisQsTileBackgroundGradient;
import com.android.systemui.res.R;
import com.android.systemui.scene.shared.flag.SceneContainerFlag;
import com.android.systemui.statusbar.notification.ColorUpdateLogger;
import com.android.systemui.statusbar.notification.footer.shared.NotifRedesignFooter;
import com.android.systemui.statusbar.notification.row.FooterViewButton;
import com.android.systemui.statusbar.notification.row.NotificationTileGradientDrawable;
import com.android.systemui.statusbar.notification.row.NotificationTileRimDrawable;
import com.android.systemui.statusbar.notification.row.StackScrollerDecorView;
import com.android.systemui.statusbar.notification.stack.AnimationProperties;
import com.android.systemui.statusbar.notification.stack.ExpandableViewState;
import com.android.systemui.statusbar.notification.stack.ViewState;
import com.android.systemui.util.DrawableDumpKt;
import com.android.systemui.util.DumpUtilsKt;

import java.io.PrintWriter;
import java.util.function.Consumer;

public class FooterView extends StackScrollerDecorView {
    private static final String TAG = "FooterView";

    public static final int LAYOUT_NORMAL = 0;
    public static final int LAYOUT_SIDE = 1;
    public static final int LAYOUT_FLOATING_BOTTOM = 2;

    private static final float FLOATING_HIDDEN_SCALE = 0.85f;
    private static final float FLOATING_PRESSED_SCALE = 0.92f;
    private static final long FLOATING_PRESS_DOWN_MS = 90L;
    private static final long FLOATING_PRESS_UP_MS = 180L;

    private FooterViewButton mClearAllButton;
    private ImageButton mSideClearAllButton;
    private View mFooterButtons;
    private int mFloatingLayoutMode = LAYOUT_NORMAL;
    private boolean mFooterLabelVisible;
    private int mContentPaddingTop;
    private FooterViewButton mManageOrHistoryButton;
    // The settings & history buttons replace the single manage/history button in the redesign
    private FooterViewButton mSettingsButton;
    private FooterViewButton mHistoryButton;
    private boolean mShouldBeHidden;
    private boolean mIsBlurSupported;
    private ContentObserver mCosTileBackgroundObserver;
    @Nullable private LunarisQsTileBackgroundGradient mTileBackgroundGradient;

    // Footer label
    private TextView mSeenNotifsFooterTextView;

    private @StringRes int mClearAllButtonTextId;
    private @StringRes int mClearAllButtonDescriptionId;
    private @StringRes int mManageOrHistoryButtonTextId;
    private @StringRes int mManageOrHistoryButtonDescriptionId;
    private @StringRes int mMessageStringId;
    private @DrawableRes int mMessageIconId;

    private OnClickListener mClearAllButtonClickListener;

    private static final VibrationEffect EFFECT_CLICK =
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK);

    private final Vibrator mVibrator;

    public FooterView(Context context, AttributeSet attrs) {
        super(context, attrs);
        mVibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (MistQsMode.isEnabled()) {
            mCosTileBackgroundObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    updateColors();
                }
            };
            mContext.getContentResolver().registerContentObserver(
                    Settings.Secure.getUriFor(QsCosTileBackground.SETTING),
                    false, mCosTileBackgroundObserver, UserHandle.USER_ALL);
            updateColors();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mCosTileBackgroundObserver != null) {
            mContext.getContentResolver().unregisterContentObserver(mCosTileBackgroundObserver);
            mCosTileBackgroundObserver = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected View findContentView() {
        return findViewById(R.id.content);
    }

    protected View findSecondaryView() {
        return findViewById(R.id.dismiss_text);
    }

    /** Whether the "Clear all" button is currently visible. */
    public boolean isClearAllButtonVisible() {
        return isSecondaryVisible();
    }

    public boolean isSideLayout() {
        return mFloatingLayoutMode == LAYOUT_SIDE;
    }

    public boolean isBottomFloatingLayout() {
        return mFloatingLayoutMode == LAYOUT_FLOATING_BOTTOM;
    }

    public boolean isFloatingClearAllLayout() {
        return mFloatingLayoutMode != LAYOUT_NORMAL;
    }

    public void setSideLayout(boolean sideLayout) {
        setFloatingLayoutMode(sideLayout ? LAYOUT_SIDE : LAYOUT_NORMAL);
    }

    public void setFloatingLayoutMode(int mode) {
        if (mFloatingLayoutMode == mode) return;
        boolean wasFloating = isFloatingClearAllLayout();
        boolean isFloating = mode != LAYOUT_NORMAL;
        int prevButtonSize = getFloatingButtonSizePx();
        boolean clearAllVisible = isSecondaryVisible();
        if (wasFloating != isFloating) {
            setSecondaryVisible(false, false, null);
        }
        mFloatingLayoutMode = mode;
        mSecondaryView = isFloating ? mSideClearAllButton : mClearAllButton;
        mFooterButtons.setVisibility(isFloating ? GONE : VISIBLE);
        if (!isFloating) {
            mSideClearAllButton.animate().cancel();
            mSideClearAllButton.setScaleX(1f);
            mSideClearAllButton.setScaleY(1f);
            mSideClearAllButton.setVisibility(GONE);
            mContent.animate().cancel();
            mContent.setScaleX(1f);
            mContent.setScaleY(1f);
        } else if (!wasFloating) {
            mSideClearAllButton.setVisibility(INVISIBLE);
        }
        mContent.setPadding(mContent.getPaddingLeft(), isFloating ? 0 : mContentPaddingTop,
                mContent.getPaddingRight(), mContent.getPaddingBottom());
        updateFloatingButtonDimensions();
        setFooterLabelVisible(mFooterLabelVisible);
        if (wasFloating != isFloating) {
            setSecondaryVisible(clearAllVisible, false, null);
        }
        if (isFloating && prevButtonSize != getFloatingButtonSizePx()
                && (QsCosTileBackground.isEnabled(mContext) || mTileBackgroundGradient != null)) {
            updateColors();
        }
        requestLayout();
    }

    private int getFloatingButtonSizePx() {
        return getResources().getDimensionPixelSize(
                mFloatingLayoutMode == LAYOUT_FLOATING_BOTTOM
                        ? R.dimen.separate_shade_clear_all_size
                        : R.dimen.notification_side_clear_all_size);
    }

    private void updateFloatingButtonDimensions() {
        if (mSideClearAllButton == null || mContent == null) return;
        boolean floating = isFloatingClearAllLayout();
        int buttonSize = getFloatingButtonSizePx();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mSideClearAllButton.getLayoutParams();
        if (lp != null && (lp.width != buttonSize || lp.height != buttonSize)) {
            lp.width = buttonSize;
            lp.height = buttonSize;
            mSideClearAllButton.setLayoutParams(lp);
        }
        mContent.setMinimumHeight(floating ? buttonSize : 0);
    }

    @Override
    public boolean hasNoContentHeight() {
        return isFloatingClearAllLayout() || super.hasNoContentHeight();
    }

    @Override
    public void setContentVisible(boolean visible, boolean animate,
            Consumer<Boolean> onAnimationEnded) {
        boolean shouldScale = isFloatingClearAllLayout() && animate
                && isContentVisible() != visible && mContent != null;
        if (shouldScale && visible) {
            mContent.setScaleX(FLOATING_HIDDEN_SCALE);
            mContent.setScaleY(FLOATING_HIDDEN_SCALE);
        }
        super.setContentVisible(visible, animate, onAnimationEnded);
        if (mContent == null) return;
        if (shouldScale) {
            float targetScale = visible ? 1f : FLOATING_HIDDEN_SCALE;
            mContent.animate().scaleX(targetScale).scaleY(targetScale);
        } else if (!animate) {
            mContent.setScaleX(1f);
            mContent.setScaleY(1f);
        }
    }

    @Override
    protected void setSecondaryVisible(boolean visible, boolean animate,
            Consumer<Boolean> onAnimationEnded) {
        boolean shouldScale = isFloatingClearAllLayout() && animate
                && isSecondaryVisible() != visible && mSideClearAllButton != null;
        if (shouldScale && visible) {
            mSideClearAllButton.setScaleX(FLOATING_HIDDEN_SCALE);
            mSideClearAllButton.setScaleY(FLOATING_HIDDEN_SCALE);
        }
        super.setSecondaryVisible(visible, animate, onAnimationEnded);
        if (mSideClearAllButton == null) return;
        if (shouldScale) {
            float targetScale = visible ? 1f : FLOATING_HIDDEN_SCALE;
            mSideClearAllButton.animate().scaleX(targetScale).scaleY(targetScale);
        } else if (!animate) {
            mSideClearAllButton.setScaleX(1f);
            mSideClearAllButton.setScaleY(1f);
        }
    }

    /** See {@link this#setClearAllButtonVisible(boolean, boolean, Consumer)}. */
    public void setClearAllButtonVisible(boolean visible, boolean animate) {
        setClearAllButtonVisible(visible, animate, /* onAnimationEnded = */ null);
    }

    /**
     * Set the visibility of the "Manage"/"History" button to {@code visible}. This is replaced by
     * two separate buttons in the redesign.
     */
    public void setManageOrHistoryButtonVisible(boolean visible) {
        NotifRedesignFooter.assertInLegacyMode();
        mManageOrHistoryButton.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** Set the visibility of the Settings button to {@code visible}. */
    public void setSettingsButtonVisible(boolean visible) {
        if (NotifRedesignFooter.isUnexpectedlyInLegacyMode()) {
            return;
        }
        mSettingsButton.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** Set the visibility of the History button to {@code visible}. */
    public void setHistoryButtonVisible(boolean visible) {
        if (NotifRedesignFooter.isUnexpectedlyInLegacyMode()) {
            return;
        }
        mHistoryButton.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /**
     * Set the visibility of the "Clear all" button to {@code visible}. Animate the change if
     * {@code animate} is true.
     */
    public void setClearAllButtonVisible(boolean visible, boolean animate,
            Consumer<Boolean> onAnimationEnded) {
        setSecondaryVisible(visible, animate, onAnimationEnded);
    }

    /** See {@link this#setShouldBeHidden} below. */
    public boolean shouldBeHidden() {
        return mShouldBeHidden;
    }

    /**
     * Whether this view's visibility should be set to INVISIBLE. Note that this is different from
     * the {@link StackScrollerDecorView#setVisible} method, which in turn handles visibility
     * transitions between VISIBLE and GONE.
     */
    public void setShouldBeHidden(boolean hide) {
        mShouldBeHidden = hide;
    }

    @Override
    public void dump(PrintWriter pwOriginal, String[] args) {
        IndentingPrintWriter pw = DumpUtilsKt.asIndenting(pwOriginal);
        super.dump(pw, args);
        DumpUtilsKt.withIncreasedIndent(pw, () -> {
            // TODO: b/375010573 - update dumps for redesign
            pw.println("visibility: " + DumpUtilsKt.visibilityString(getVisibility()));
            if (mManageOrHistoryButton != null)
                pw.println("mManageOrHistoryButton visibility: "
                        + DumpUtilsKt.visibilityString(mManageOrHistoryButton.getVisibility()));
            if (mClearAllButton != null)
                pw.println("mClearAllButton visibility: "
                        + DumpUtilsKt.visibilityString(mClearAllButton.getVisibility()));
        });
    }

    /** Set the text label for the "Clear all" button. */
    public void setClearAllButtonText(@StringRes int textId) {
        if (mClearAllButtonTextId == textId) {
            return; // nothing changed
        }
        mClearAllButtonTextId = textId;
        updateClearAllButtonText();
    }

    private void updateClearAllButtonText() {
        if (mClearAllButtonTextId == 0) {
            return; // not initialized yet
        }
        mClearAllButton.setText(getContext().getString(mClearAllButtonTextId));
    }

    /** Set the accessibility content description for the "Clear all" button. */
    public void setClearAllButtonDescription(@StringRes int contentDescriptionId) {
        if (mClearAllButtonDescriptionId == contentDescriptionId) {
            return; // nothing changed
        }
        mClearAllButtonDescriptionId = contentDescriptionId;
        updateClearAllButtonDescription();
    }

    private void updateClearAllButtonDescription() {
        if (mClearAllButtonDescriptionId == 0) {
            return; // not initialized yet
        }
        mClearAllButton.setContentDescription(getContext().getString(mClearAllButtonDescriptionId));
        mSideClearAllButton.setContentDescription(mClearAllButton.getContentDescription());
    }

    /** Set the text label for the "Manage"/"History" button. */
    public void setManageOrHistoryButtonText(@StringRes int textId) {
        NotifRedesignFooter.assertInLegacyMode();
        if (mManageOrHistoryButtonTextId == textId) {
            return; // nothing changed
        }
        mManageOrHistoryButtonTextId = textId;
        updateManageOrHistoryButtonText();
    }

    private void updateManageOrHistoryButtonText() {
        NotifRedesignFooter.assertInLegacyMode();
        if (mManageOrHistoryButtonTextId == 0) {
            return; // not initialized yet
        }
        mManageOrHistoryButton.setText(getContext().getString(mManageOrHistoryButtonTextId));
    }

    /** Set the accessibility content description for the "Clear all" button. */
    public void setManageOrHistoryButtonDescription(@StringRes int contentDescriptionId) {
        NotifRedesignFooter.assertInLegacyMode();
        if (mManageOrHistoryButtonDescriptionId == contentDescriptionId) {
            return; // nothing changed
        }
        mManageOrHistoryButtonDescriptionId = contentDescriptionId;
        updateManageOrHistoryButtonDescription();
    }

    private void updateManageOrHistoryButtonDescription() {
        NotifRedesignFooter.assertInLegacyMode();
        if (mManageOrHistoryButtonDescriptionId == 0) {
            return; // not initialized yet
        }
        mManageOrHistoryButton.setContentDescription(
                getContext().getString(mManageOrHistoryButtonDescriptionId));
    }

    /** Set the string for a message to be shown instead of the buttons. */
    public void setMessageString(@StringRes int messageId) {
        if (mMessageStringId == messageId) {
            return; // nothing changed
        }
        mMessageStringId = messageId;
        updateMessageString();
    }

    private void updateMessageString() {
        if (mMessageStringId == 0) {
            return; // not initialized yet
        }
        String messageString = getContext().getString(mMessageStringId);
        mSeenNotifsFooterTextView.setText(messageString);
    }

    /** Set the icon to be shown before the message (see {@link #setMessageString(int)}). */
    public void setMessageIcon(@DrawableRes int iconId) {
        if (mMessageIconId == iconId) {
            return; // nothing changed
        }
        mMessageIconId = iconId;
        updateMessageIcon();
    }

    private void updateMessageIcon() {
        if (mMessageIconId == 0) {
            return; // not initialized yet
        }
        int unlockIconSize = getResources()
                .getDimensionPixelSize(R.dimen.notifications_unseen_footer_icon_size);
        @SuppressLint("UseCompatLoadingForDrawables")
        Drawable messageIcon = getContext().getDrawable(mMessageIconId);
        if (messageIcon != null) {
            messageIcon.setBounds(0, 0, unlockIconSize, unlockIconSize);
            mSeenNotifsFooterTextView
                    .setCompoundDrawablesRelative(messageIcon, null, null, null);
        }
    }

    @Override
    protected void onFinishInflate() {
        ColorUpdateLogger colorUpdateLogger = ColorUpdateLogger.getInstance();
        if (colorUpdateLogger != null) {
            colorUpdateLogger.logTriggerEvent("Footer.onFinishInflate()");
        }
        super.onFinishInflate();
        mClearAllButton = (FooterViewButton) findSecondaryView();
        mFooterButtons = (View) mClearAllButton.getParent();
        mContentPaddingTop = mContent.getPaddingTop();
        mSideClearAllButton = new ImageButton(mContext);
        mSideClearAllButton.setImageResource(R.drawable.ic_close);
        mSideClearAllButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        mSideClearAllButton.setContentDescription(
                getContext().getString(R.string.accessibility_clear_all));
        mSideClearAllButton.setVisibility(GONE);
        mSideClearAllButton.setPadding(0, 0, 0, 0);
        mSideClearAllButton.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        mSideClearAllButton.setClipToOutline(true);
        mSideClearAllButton.setElevation(0f);
        mSideClearAllButton.setOutlineAmbientShadowColor(Color.TRANSPARENT);
        mSideClearAllButton.setOutlineSpotShadowColor(Color.TRANSPARENT);
        mSideClearAllButton.setOnTouchListener((v, event) -> {
            if (!v.isClickable()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(FLOATING_PRESSED_SCALE).scaleY(FLOATING_PRESSED_SCALE)
                        .setDuration(FLOATING_PRESS_DOWN_MS)
                        .setInterpolator(Interpolators.FAST_OUT_SLOW_IN)
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(FLOATING_PRESS_UP_MS)
                        .setInterpolator(Interpolators.FAST_OUT_SLOW_IN)
                        .start();
            }
            return false;
        });
        int sideButtonSize = getFloatingButtonSizePx();
        setClipToPadding(false);
        FrameLayout contentFrame = (FrameLayout) mContent;
        contentFrame.setClipChildren(false);
        contentFrame.setClipToPadding(false);
        contentFrame.addView(mSideClearAllButton,
                new FrameLayout.LayoutParams(sideButtonSize, sideButtonSize, Gravity.CENTER));
        if (NotifRedesignFooter.isEnabled()) {
            mSettingsButton = findViewById(R.id.settings_button);
            mHistoryButton = findViewById(R.id.history_button);
        } else {
            mManageOrHistoryButton = findViewById(R.id.manage_text);
        }
        mSeenNotifsFooterTextView = findViewById(R.id.unlock_prompt_footer);
        updateContent();
        updateColors();
    }

    /** Show a message instead of the footer buttons. */
    public void setFooterLabelVisible(boolean isVisible) {
        // Note: hiding the buttons is handled in the FooterViewModel
        mFooterLabelVisible = isVisible;
        mSeenNotifsFooterTextView.setVisibility(
                isVisible && !isFloatingClearAllLayout() ? VISIBLE : GONE);
    }

    /** Set onClickListener for the notification settings button. */
    public void setSettingsButtonClickListener(OnClickListener listener) {
        if (NotifRedesignFooter.isUnexpectedlyInLegacyMode()) {
            return;
        }
        mSettingsButton.setOnClickListener(withHaptics(listener));
    }

    /** Set onClickListener for the notification history button. */
    public void setHistoryButtonClickListener(OnClickListener listener) {
        if (NotifRedesignFooter.isUnexpectedlyInLegacyMode()) {
            return;
        }
        mHistoryButton.setOnClickListener(withHaptics(listener));
    }

    /**
     * Set onClickListener for the manage/history button. This is replaced by two separate buttons
     * in the redesign.
     */
    public void setManageButtonClickListener(OnClickListener listener) {
        NotifRedesignFooter.assertInLegacyMode();
        mManageOrHistoryButton.setOnClickListener(withHaptics(listener));
    }

    /** Set onClickListener for the clear all (end) button. */
    public void setClearAllButtonClickListener(OnClickListener listener) {
        if (mClearAllButtonClickListener == listener) return;
        mClearAllButtonClickListener = listener;
        mClearAllButton.setOnClickListener(withHaptics(listener));
        mSideClearAllButton.setOnClickListener(listener == null ? null : withHaptics(listener));
        mSideClearAllButton.setClickable(listener != null);
    }

    private OnClickListener withHaptics(OnClickListener listener) {
        return v -> {
            mVibrator.vibrate(EFFECT_CLICK);
            if (listener != null) listener.onClick(v);
        };
    }

    /**
     * Whether the touch is outside the Clear all button.
     */
    public boolean isOnEmptySpace(float touchX, float touchY) {
        SceneContainerFlag.assertInLegacyMode();
        return touchX < mContent.getX()
                || touchX > mContent.getX() + mContent.getWidth()
                || touchY < mContent.getY()
                || touchY > mContent.getY() + mContent.getHeight();
    }

    private void updateContent() {
        updateClearAllButtonText();
        updateClearAllButtonDescription();

        if (!NotifRedesignFooter.isEnabled()) {
            updateManageOrHistoryButtonText();
            updateManageOrHistoryButtonDescription();
        }

        updateMessageString();
        updateMessageIcon();
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        ColorUpdateLogger colorUpdateLogger = ColorUpdateLogger.getInstance();
        if (colorUpdateLogger != null) {
            colorUpdateLogger.logTriggerEvent("Footer.onConfigurationChanged()");
        }
        super.onConfigurationChanged(newConfig);
        updateFloatingButtonDimensions();
        updateColors();
        updateContent();
    }

    public void setTileBackgroundGradient(@Nullable LunarisQsTileBackgroundGradient gradient) {
        if (mTileBackgroundGradient == gradient) return;
        mTileBackgroundGradient = gradient;
        updateColors();
    }

    /**
     * Update the text and background colors for the current color palette and night mode setting.
     */
    public void updateColors() {
        Resources.Theme theme = mContext.getTheme();
        final @ColorInt int onSurface = mContext.getColor(
                com.android.internal.R.color.materialColorOnSurface);
        // Same resource, separate drawables to prevent touch effects from showing on the wrong
        // button.
        final Drawable clearAllBg = theme.getDrawable(R.drawable.notif_footer_btn_background);
        final Drawable sideClearAllBg = theme.getDrawable(
                R.drawable.notif_footer_side_btn_background);
        final Drawable settingsBg = theme.getDrawable(R.drawable.notif_footer_btn_background);
        final Drawable historyBg = NotifRedesignFooter.isEnabled()
                ? theme.getDrawable(R.drawable.notif_footer_btn_background) : null;
        final @ColorInt int scHigh;

        final boolean cos = QsCosTileBackground.isEnabled(mContext);
        final LunarisQsTileBackgroundGradient gradient = cos ? null : mTileBackgroundGradient;
        final boolean useGradient = gradient != null && gradient.getEnabled();
        if (cos || useGradient) {
            scHigh = cos ? SurfaceEffectColors.surfaceEffect2(mContext) : 0;
            applyTileBackground(clearAllBg, scHigh, gradient, false);
            applyTileBackground(sideClearAllBg, scHigh, gradient, true);
            applyTileBackground(settingsBg, scHigh, gradient, false);
            if (historyBg != null) {
                applyTileBackground(historyBg, scHigh, gradient, false);
            }
        } else if (!notificationFooterBackgroundTintOptimization()) {
            if (notificationShadeBlur()) {
                if (mIsBlurSupported) {
                    Color backgroundColor = Color.valueOf(
                            SurfaceEffectColors.surfaceEffect1(getContext()));
                    scHigh = ColorUtils.setAlphaComponent(backgroundColor.toArgb(), 0xFF);
                    // Apply alpha on background drawables.
                    int backgroundAlpha = (int) (backgroundColor.alpha() * 0xFF);
                    clearAllBg.setAlpha(backgroundAlpha);
                    sideClearAllBg.setAlpha(backgroundAlpha);
                    settingsBg.setAlpha(backgroundAlpha);
                    if (historyBg != null) {
                        historyBg.setAlpha(backgroundAlpha);
                    }
                } else {
                    scHigh = mContext.getColor(
                            com.android.internal.R.color.materialColorSurfaceBright);
                }
            } else {
                scHigh = mContext.getColor(
                        com.android.internal.R.color.materialColorSurfaceBright);
            }
            if (scHigh != 0) {
                final ColorFilter bgColorFilter = new PorterDuffColorFilter(scHigh, SRC_ATOP);
                clearAllBg.setColorFilter(bgColorFilter);
                sideClearAllBg.setColorFilter(bgColorFilter);
                settingsBg.setColorFilter(bgColorFilter);
                if (NotifRedesignFooter.isEnabled()) {
                    historyBg.setColorFilter(bgColorFilter);
                }
            }
        } else {
            scHigh = 0;
            if (notificationShadeBlur() && mIsBlurSupported) {
                Color backgroundColor = Color.valueOf(
                        SurfaceEffectColors.surfaceEffect1(getContext()));
                int tileBgRgb = ColorUtils.setAlphaComponent(backgroundColor.toArgb(), 0xFF);
                sideClearAllBg.setAlpha((int) (backgroundColor.alpha() * 0xFF));
                sideClearAllBg.setColorFilter(new PorterDuffColorFilter(tileBgRgb, SRC_ATOP));
            }
        }
        if (!useGradient && gradient != null && gradient.getRim() != null) {
            final LunarisQsRimSettings rim = gradient.getRim();
            applyTileRim(clearAllBg, rim, false);
            applyTileRim(sideClearAllBg, rim, true);
            applyTileRim(settingsBg, rim, false);
            if (historyBg != null) applyTileRim(historyBg, rim, false);
        }
        final int buttonTextColor = useGradient ? gradient.getContentColorArgb() : onSurface;
        final ColorStateList buttonIconTint = ColorStateList.valueOf(buttonTextColor);
        mClearAllButton.setBackground(clearAllBg);
        mClearAllButton.setTextColor(buttonTextColor);
        mSideClearAllButton.setBackground(sideClearAllBg);
        mSideClearAllButton.setImageTintList(buttonIconTint);
        if (NotifRedesignFooter.isEnabled()) {
            mSettingsButton.setBackground(settingsBg);
            mSettingsButton.setCompoundDrawableTintList(buttonIconTint);

            mHistoryButton.setBackground(historyBg);
            mHistoryButton.setCompoundDrawableTintList(buttonIconTint);
        } else {
            mManageOrHistoryButton.setBackground(settingsBg);
            mManageOrHistoryButton.setTextColor(buttonTextColor);
        }
        mSeenNotifsFooterTextView.setTextColor(onSurface);
        mSeenNotifsFooterTextView.setCompoundDrawableTintList(ColorStateList.valueOf(onSurface));
        ColorUpdateLogger colorUpdateLogger = ColorUpdateLogger.getInstance();
        if (colorUpdateLogger != null) {
            colorUpdateLogger.logEvent("Footer.updateColors()",
                    "textColor(onSurface)=" + hexColorString(onSurface)
                            + " backgroundTint(surfaceContainerHigh)=" + hexColorString(scHigh)
                            + " background=" + DrawableDumpKt.dumpToString(settingsBg));
        }
    }

    private void applyTileRim(Drawable background, LunarisQsRimSettings rim, boolean circular) {
        RippleDrawable ripple = (RippleDrawable) background.mutate();
        InsetDrawable inset = (InsetDrawable) ripple.getDrawable(0);
        GradientDrawable fill = (GradientDrawable) inset.getDrawable();
        float density = getResources().getDisplayMetrics().density;
        if (!circular && rim.getCornerRadiusDp() >= 0) {
            fill.setCornerRadii(null);
            fill.setCornerRadius(rim.getCornerRadiusDp() * density);
        }
        float[] radii;
        if (circular) {
            radii = new float[8];
            java.util.Arrays.fill(radii, getFloatingButtonSizePx() / 2f);
        } else {
            radii = fill.getCornerRadii();
            if (radii == null) {
                radii = new float[8];
                java.util.Arrays.fill(radii, fill.getCornerRadius());
            }
        }
        inset.setDrawable(null);
        inset.setDrawable(new NotificationTileRimDrawable(fill, rim, radii, density));
    }

    private void applyTileBackground(Drawable background, @ColorInt int cosColor,
            @Nullable LunarisQsTileBackgroundGradient gradient, boolean circular) {
        RippleDrawable ripple = (RippleDrawable) background.mutate();
        InsetDrawable inset = (InsetDrawable) ripple.getDrawable(0);
        GradientDrawable fill = (GradientDrawable) inset.getDrawable();
        if (gradient != null) {
            float density = getResources().getDisplayMetrics().density;
            NotificationTileGradientDrawable drawable =
                    new NotificationTileGradientDrawable(gradient, fill, 0, density);
            if (circular) {
                float[] circleRadii = new float[8];
                java.util.Arrays.fill(circleRadii, getFloatingButtonSizePx() / 2f);
                drawable.setCornerRadii(circleRadii);
            }
            inset.setDrawable(drawable);
            return;
        }
        fill.setColor(cosColor);
        CosTileBorderDrawable border =
                new CosTileBorderDrawable(getResources().getDisplayMetrics().density);
        if (circular) {
            border.setCornerRadius(getFloatingButtonSizePx() / 2f);
        } else {
            float[] radii = fill.getCornerRadii();
            if (radii != null) {
                border.setCornerRadii(radii);
            } else {
                border.setCornerRadius(fill.getCornerRadius());
            }
        }
        inset.setDrawable(null);
        LayerDrawable layers = new LayerDrawable(new Drawable[] {fill, border});
        layers.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
        inset.setDrawable(layers);
    }

    public void setIsBlurSupported(boolean isBlurSupported) {
        if (notificationShadeBlur()) {
            if (mIsBlurSupported == isBlurSupported) {
                return;
            }
            mIsBlurSupported = isBlurSupported;
            updateColors();
        }
    }

    @Override
    @NonNull
    public ExpandableViewState createExpandableViewState() {
        return new FooterViewState();
    }

    public class FooterViewState extends ExpandableViewState {
        /**
         * used to hide the content of the footer to animate.
         * #hide is applied without animation, but #hideContent has animation.
         */
        public boolean hideContent;

        /**
         * When true, skip animating Y on the next #animateTo.
         * Once true, remains true until reset in #animateTo.
         */
        public boolean resetY = false;

        @Override
        public void copyFrom(ViewState viewState) {
            super.copyFrom(viewState);
            if (viewState instanceof FooterViewState) {
                hideContent = ((FooterViewState) viewState).hideContent;
            }
        }

        @Override
        public void applyToView(View view) {
            super.applyToView(view);
            if (view instanceof FooterView) {
                FooterView footerView = (FooterView) view;
                footerView.setContentVisibleAnimated(!hideContent);
            }
        }

        @Override
        public void animateTo(View child, AnimationProperties properties) {
            if (child instanceof FooterView) {
                // Must set animateY=false before super.animateTo, which checks for animateY
                if (resetY) {
                    properties.getAnimationFilter().animateY = false;
                    resetY = false;
                }
            }
            super.animateTo(child, properties);
        }
    }
}
