/*
 * Copyright (C) 2021 The Android Open Source Project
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
package com.android.keyguard;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.VectorDrawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import com.android.systemui.Flags;
import com.android.systemui.bouncer.shared.constants.PinBouncerConstants.Color;
import com.android.systemui.bouncer.ui.BouncerColors;
import com.android.systemui.res.R;

/**
 * Similar to the {@link NumPadKey}, but displays an image.
 */
public class NumPadButton extends AlphaOptimizedImageButton implements NumPadAnimationListener {

    @Nullable
    private NumPadAnimator mAnimator;
    private final NumPadJellyController mJellyController;
    private int mOrientation;
    private int mStyleAttr;
    private boolean mIsTransparentMode;

    @DrawableRes
    private int mDrawableForTransparentMode = 0;

    @DrawableRes
    private int mDefaultDrawable = 0;

    public NumPadButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        mStyleAttr = attrs.getStyleAttribute();
        mJellyController = new NumPadJellyController(this, pressed -> {
            if (mAnimator == null) {
                return;
            }
            if (pressed) {
                mAnimator.expand();
            } else {
                mAnimator.contract();
            }
        });
        setupAnimator();
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        mOrientation = newConfig.orientation;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);

        // Set width/height to the same value to ensure a smooth circle for the bg, but shrink
        // the height to match the old pin bouncer.
        // This is only used for PIN/PUK; the main PIN pad now uses ConstraintLayout, which will
        // force our width/height to conform to the ratio in the layout.
        int width = getMeasuredWidth();

        boolean shortenHeight = mAnimator == null
                || mOrientation == Configuration.ORIENTATION_LANDSCAPE;
        int height = shortenHeight ? (int) (width * .66f) : width;

        setMeasuredDimension(getMeasuredWidth(), height);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int width = r - l;
        int height = b - t;
        if (mAnimator != null) mAnimator.onLayout(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        mJellyController.drawOverlay(canvas);
        super.onDraw(canvas);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (isEnabled() || action != MotionEvent.ACTION_DOWN) {
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    if (mAnimator != null) mAnimator.expand();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (mAnimator != null) mAnimator.contract();
                    break;
            }
            mJellyController.onTouchEvent(event);
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        if (isEnabled()) {
            mJellyController.onHoverEvent(event);
        }
        return super.onHoverEvent(event);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (!enabled) {
            mJellyController.reset();
            if (mAnimator != null) {
                mAnimator.reset();
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mJellyController.reset();
        if (mAnimator != null) {
            mAnimator.reset();
        }
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (!isVisible) {
            mJellyController.reset();
            if (mAnimator != null) {
                mAnimator.reset();
            }
        }
    }

    void resetJelly() {
        mJellyController.reset();
    }

    /**
     * Reload colors from resources.
     **/
    public void reloadColors() {
        if (mAnimator != null) mAnimator.reloadColors(getContext());

        int textColorResId = mIsTransparentMode ? Color.actionWithAutoConfirm : Color.action;
        int imageColor = getContext().getColor(textColorResId);
        ((VectorDrawable) getDrawable()).setTintList(ColorStateList.valueOf(imageColor));
        syncJellyColors();
    }

    private void syncJellyColors() {
        if (mAnimator != null) {
            mJellyController.updateColors(
                    mAnimator.getNormalBackgroundColor(),
                    mAnimator.getPressedBackgroundColor(),
                    mAnimator.getTextColorPrimary());
        } else {
            int textColorResId = mIsTransparentMode ? Color.actionWithAutoConfirm : Color.action;
            int imageColor = getContext().getColor(textColorResId);
            int pressedBgColor = getContext().getColor(Color.bgPressed);
            mJellyController.updateColors(0, pressedBgColor, imageColor);
        }
    }

    @Override
    public void setProgress(float progress) {
        if (mAnimator != null) {
            mAnimator.setProgress(progress);
        }
    }

    /**
     * Set whether button is transparent mode.
     *
     * @param isTransparentMode
     */
    public void setTransparentMode(boolean isTransparentMode) {
        if (mIsTransparentMode == isTransparentMode) {
            return;
        }

        mIsTransparentMode = isTransparentMode;

        if (isTransparentMode) {
            if (mDrawableForTransparentMode != 0) {
                setImageResource(mDrawableForTransparentMode);
            }
        } else {
            if (mDefaultDrawable != 0) {
                setImageResource(mDefaultDrawable);
            }
        }
        setupAnimator();
        reloadColors();
        requestLayout();
    }

    /**
     * Set up the animator for the NumPadButton.
     */
    private void setupAnimator() {
        if (mAnimator != null) {
            mAnimator.reset();
        }
        Drawable background = getBackground();
        if (background instanceof GradientDrawable) {
            mAnimator = new NumPadAnimator(getContext(), background.mutate(),
                    mStyleAttr, getDrawable());
            if (getWidth() > 0 && getHeight() > 0) {
                mAnimator.onLayout(getWidth(), getHeight());
            }
        } else {
            mAnimator = null;
        }
        syncJellyColors();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setTextEntryKey(true);
    }

    /**
     * Drawable to use when transparent mode is enabled
     */
    public void setDrawableForTransparentMode(@DrawableRes int drawableResId) {
        mDrawableForTransparentMode = drawableResId;
    }

    /**
     * Drawable to use when transparent mode is not enabled.
     */
    public void setDefaultDrawable(@DrawableRes int drawableResId) {
        mDefaultDrawable = drawableResId;
        setImageResource(mDefaultDrawable);
    }
}
