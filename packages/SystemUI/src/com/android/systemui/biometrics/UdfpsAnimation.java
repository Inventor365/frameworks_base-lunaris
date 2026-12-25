/**
 * Copyright (C) 2019 The Android Open Source Project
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

package com.android.systemui.biometrics;

import static android.content.Intent.ACTION_USER_SWITCHED;

import static com.android.systemui.doze.util.BurnInHelperKt.getBurnInOffset;
import static com.android.systemui.doze.util.BurnInHelperKt.getBurnInProgressOffset;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.hardware.fingerprint.FingerprintSensorPropertiesInternal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.AttributeSet;
import android.util.DisplayUtils;
import android.util.Log;
import android.util.MathUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;

import com.android.systemui.Dependency;
import com.android.systemui.res.R;
import com.android.systemui.plugins.statusbar.StatusBarStateController;
import com.android.systemui.statusbar.policy.KeyguardStateController;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UdfpsAnimation extends ImageView {

    private static final boolean DEBUG = false;
    private static final String LOG_TAG = "UdfpsAnimations";

    private boolean mShowing = false;
    private Context mContext;
    private int mAnimationSize;
    private int mAnimationOffset;

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final int DEFAULT_FRAME_DURATION_MS = 16;

    private static final ExecutorService sDecoder = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "UdfpsAnimDecoder"));

    private final Handler mFrameHandler = new Handler(Looper.getMainLooper());
    private final FrameDrawable mFrameDrawable = new FrameDrawable();
    // One frame on screen, one waiting for its time and one being decoded.
    private final Bitmap[] mBuffers = new Bitmap[3];
    private Frames mFrames;
    private long mPlayGeneration;

    private float[] mFrameOffsets;
    private float mCycleMs;
    private long mStartTime;
    private int mQueued;
    private boolean mDecoding;
    private int mShownSlot = -1;
    private int mPendingSeq = -1;
    private int mPendingSlot = -1;
    private int mNextSeq = -1;
    private int mNextSlot = -1;

    private final WindowManager.LayoutParams mAnimParams = new WindowManager.LayoutParams();
    private WindowManager mWindowManager;

    private boolean mIsKeyguard;

    private final int mMaxBurnInOffsetX;
    private final int mMaxBurnInOffsetY;

    private final KeyguardStateController mKeyguardStateController;
    private FingerprintSensorPropertiesInternal mProps;
    private final Executor mBackgroundExecutor;
    private final Executor mMainExecutor;
    private final ContentObserver mSettingsObserver;
    private final Configuration mAnimationConfiguration;

    private boolean mAnimationAdded = false;
    private boolean mAnimationRequested;
    private boolean mAnimationLoading;
    private volatile boolean mDestroyed;
    private String mAnimationPackage;
    private boolean mDisabledByUser;
    private boolean mReloadAnimation = true;
    private volatile int mAnimationLoadGeneration;

    // Default values from dimens
    private int mDefaultAnimationSize;
    private int mDefaultAnimationOffset;

    private final KeyguardStateController.Callback keyguardStateCallback = new KeyguardStateController.Callback() {
        @Override
        public void onKeyguardFadingAwayChanged() {
            removeAnimation();
        }
        @Override
        public void onKeyguardGoingAwayChanged() {
            removeAnimation();
        }
    };

    private BroadcastReceiver mIntentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            final String action = intent.getAction();
            if (Intent.ACTION_USER_SWITCHED.equals(action)) {
                hide();
                updateAnimationStyle();
                updateAnimationDimensions();
            }
        }
    };

    public UdfpsAnimation(Context context, WindowManager windowManager,
           FingerprintSensorPropertiesInternal props,
           Executor backgroundExecutor, Executor mainExecutor) {
        super(context);
        mContext = context;
        mProps = props;
        mBackgroundExecutor = backgroundExecutor;
        mMainExecutor = mainExecutor;
        mAnimationConfiguration = new Configuration(context.getResources().getConfiguration());

        mWindowManager = windowManager;

        mKeyguardStateController = Dependency.get(KeyguardStateController.class);

        float scaleFactor = getDisplayFactor();

        mMaxBurnInOffsetX = (int) (context.getResources()
            .getDimensionPixelSize(R.dimen.udfps_burn_in_offset_x) * scaleFactor);
        mMaxBurnInOffsetY = (int) (context.getResources()
            .getDimensionPixelSize(R.dimen.udfps_burn_in_offset_y) * scaleFactor);

        mDefaultAnimationSize = mContext.getResources().getDimensionPixelSize(R.dimen.udfps_animation_size);
        mDefaultAnimationOffset = mContext.getResources().getDimensionPixelSize(R.dimen.udfps_animation_offset);

        updateAnimationDimensions();

        mAnimParams.format = PixelFormat.TRANSLUCENT;
        mAnimParams.type = WindowManager.LayoutParams.TYPE_VOLUME_OVERLAY; // it must be behind Udfps icon
        mAnimParams.flags =  WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        mAnimParams.gravity = Gravity.TOP | Gravity.LEFT;
        // Position against the whole display, not the area below the status bar.
        mAnimParams.setFitInsetsTypes(0);
        mAnimParams.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;

        setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        setBackground(mFrameDrawable);

        mSettingsObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange) {
                onSettingsChanged();
            }
        };
        mContext.getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(UdfpsThemes.SETTING), false, mSettingsObserver,
                UserHandle.USER_ALL);
        for (String setting : new String[] {
                Settings.System.UDFPS_ANIM_ENABLED,
                Settings.System.UDFPS_ANIM_SIZE, Settings.System.UDFPS_ANIM_OFFSET}) {
            mContext.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(setting), false, mSettingsObserver,
                    UserHandle.USER_ALL);
        }
        mContext.registerReceiverAsUser(mIntentReceiver, UserHandle.ALL,
                new IntentFilter(ACTION_USER_SWITCHED), null, null);
        updateAnimationStyle();
    }

    private void updateAnimationDimensions() {
        int sizeScale = Settings.System.getIntForUser(mContext.getContentResolver(),
                Settings.System.UDFPS_ANIM_SIZE, 50, UserHandle.USER_CURRENT);
        
        int offsetScale = Settings.System.getIntForUser(mContext.getContentResolver(),
                Settings.System.UDFPS_ANIM_OFFSET, 0, UserHandle.USER_CURRENT);

        mAnimationSize = (int) (mDefaultAnimationSize * (0.5f + (sizeScale / 100.0f)));
        
        float density = mContext.getResources().getDisplayMetrics().density;
        mAnimationOffset = mDefaultAnimationOffset + (int) (offsetScale * density);

        mAnimParams.height = mAnimationSize;
        mAnimParams.width = mAnimationSize;
        updatePosition();

        if (DEBUG) {
            Log.d(LOG_TAG, "updateAnimationDimensions: sizeScale=" + sizeScale + 
                           ", offsetScale=" + offsetScale +
                           ", mAnimationSize=" + mAnimationSize + 
                           ", mAnimationOffset=" + mAnimationOffset);
        }

        if (mShowing) {
            try {
                mWindowManager.updateViewLayout(this, mAnimParams);
            } catch (RuntimeException e) {
                Log.e(LOG_TAG, "Error updating view layout", e);
            }
        }
    }

    private void addAnimation() {
        if (!mAnimationAdded) {
            mKeyguardStateController.addCallback(keyguardStateCallback);
            mAnimationAdded = true;
        }
    }

    private void updateAnimationStyle() {
        if (mDestroyed) return;

        mDisabledByUser = Settings.System.getIntForUser(mContext.getContentResolver(),
                Settings.System.UDFPS_ANIM_ENABLED, 1, UserHandle.USER_CURRENT) == 0;
        final String overlay = mDisabledByUser ? null : UdfpsThemes.overlayPackage(mContext,
                UdfpsThemes.CATEGORY_ANIMATION);
        if (!mReloadAnimation && Objects.equals(overlay, mAnimationPackage)) return;

        mReloadAnimation = false;
        mAnimationPackage = overlay;
        final int generation = ++mAnimationLoadGeneration;
        final boolean animationRequested = mAnimationRequested;
        hide();
        mAnimationRequested = animationRequested;
        mFrames = null;
        Arrays.fill(mBuffers, null);
        mAnimationLoading = overlay != null;
        if (!mAnimationLoading) return;

        mBackgroundExecutor.execute(() -> {
            if (mDestroyed || generation != mAnimationLoadGeneration) return;

            final Frames frames = loadFrames(overlay);
            mMainExecutor.execute(() -> {
                if (mDestroyed || generation != mAnimationLoadGeneration) return;

                mAnimationLoading = false;
                mFrames = frames;
                if (mAnimationRequested) show();
            });
        });
    }

    /** Reads the frame list only; the frames are decoded one at a time while playing. */
    private Frames loadFrames(String overlay) {
        try {
            final UdfpsThemes.Resource animation = UdfpsThemes.findDrawable(mContext, overlay,
                    UdfpsThemes.ANIMATION);
            if (animation == null) return null;

            final Resources resources = animation.getResources();
            final ArrayList<int[]> items = new ArrayList<>();
            final boolean oneShot;
            try (XmlResourceParser parser = resources.getXml(animation.getId())) {
                int type;
                while ((type = parser.next()) != XmlPullParser.START_TAG
                        && type != XmlPullParser.END_DOCUMENT) {
                    // Skip to the root element
                }
                if (type != XmlPullParser.START_TAG
                        || !"animation-list".equals(parser.getName())) {
                    Log.w(LOG_TAG, "Not an animation-list: " + overlay);
                    return null;
                }
                oneShot = parser.getAttributeBooleanValue(ANDROID_NS, "oneshot", false);
                final int depth = parser.getDepth();
                while ((type = parser.next()) != XmlPullParser.END_DOCUMENT
                        && (type != XmlPullParser.END_TAG || parser.getDepth() > depth)) {
                    if (type != XmlPullParser.START_TAG || !"item".equals(parser.getName())) {
                        continue;
                    }
                    final int id = parser.getAttributeResourceValue(ANDROID_NS, "drawable", 0);
                    final int duration = parser.getAttributeIntValue(ANDROID_NS, "duration",
                            DEFAULT_FRAME_DURATION_MS);
                    if (id != 0) items.add(new int[] {id, Math.max(duration, 1)});
                }
            }
            return items.isEmpty() ? null : new Frames(resources, items, oneShot);
        } catch (XmlPullParserException | IOException | RuntimeException e) {
            Log.w(LOG_TAG, "Failed to load animation " + overlay, e);
            return null;
        }
    }

    public boolean isAnimationEnabled() {
        return mAnimationLoading || mFrames != null;
    }

    public boolean isDisabledByUser() {
        return mDisabledByUser;
    }

    private void startFrames() {
        stopFrames();
        if (mFrames == null) return;
        // Like AnimationDrawable, a frame stays up for at least one display frame.
        final float interval = 1000f / Math.max(
                mWindowManager.getDefaultDisplay().getRefreshRate(), 1f);
        final int count = mFrames.ids.length;
        mFrameOffsets = new float[count];
        float offset = 0f;
        for (int i = 0; i < count; i++) {
            mFrameOffsets[i] = offset;
            offset += Math.max(1, (float) Math.ceil(mFrames.durations[i] / interval)) * interval;
        }
        mCycleMs = offset;
        mStartTime = SystemClock.uptimeMillis();
        mQueued = -1;
        decodeNext(mPlayGeneration);
    }

    private void stopFrames() {
        mPlayGeneration++;
        mFrameHandler.removeCallbacksAndMessages(null);
        mDecoding = false;
        mShownSlot = -1;
        mPendingSeq = -1;
        mPendingSlot = -1;
        mNextSeq = -1;
        mNextSlot = -1;
        mFrameDrawable.setBitmap(null);
    }

    private int freeSlot() {
        for (int i = 0; i < mBuffers.length; i++) {
            if (i != mShownSlot && i != mPendingSlot && i != mNextSlot) return i;
        }
        return -1;
    }

    // Frames are numbered across loops; a decoder that falls behind skips to the current one.
    private int seqAt(long now) {
        final long elapsed = Math.max(0, now - mStartTime);
        final int cycles = (int) (elapsed / mCycleMs);
        final float offset = elapsed - cycles * mCycleMs;
        int index = 0;
        while (index + 1 < mFrameOffsets.length && mFrameOffsets[index + 1] <= offset) index++;
        return cycles * mFrameOffsets.length + index;
    }

    private long dueAt(int seq) {
        final int count = mFrameOffsets.length;
        return mStartTime + (long) ((seq / count) * mCycleMs + mFrameOffsets[seq % count]);
    }

    private void decodeNext(long generation) {
        if (mDecoding || mFrames == null) return;
        final int slot = freeSlot();
        if (slot < 0) return;
        final int count = mFrames.ids.length;
        int seq = Math.max(mQueued + 1, seqAt(SystemClock.uptimeMillis()));
        if (mFrames.oneShot && seq >= count) {
            if (mQueued >= count - 1) return;
            seq = count - 1;
        }
        mQueued = seq;
        mDecoding = true;
        final Resources resources = mFrames.resources;
        final int id = mFrames.ids[seq % count];
        final Bitmap reuse = mBuffers[slot];
        final int frameSeq = seq;
        sDecoder.execute(() -> {
            final Bitmap frame = decode(resources, id, reuse);
            mFrameHandler.post(() -> onDecoded(frameSeq, slot, frame, generation));
        });
    }

    private void onDecoded(int seq, int slot, Bitmap frame, long generation) {
        if (generation != mPlayGeneration) return;
        mDecoding = false;
        if (frame == null) {
            Log.w(LOG_TAG, "Failed to decode frame " + seq % mFrameOffsets.length);
            return;
        }
        mBuffers[slot] = frame;
        if (mPendingSeq < 0) {
            mPendingSeq = seq;
            mPendingSlot = slot;
            scheduleShow(seq, generation);
        } else {
            mNextSeq = seq;
            mNextSlot = slot;
        }
        decodeNext(generation);
    }

    private void scheduleShow(int seq, long generation) {
        final long delay = Math.max(0, dueAt(seq) - SystemClock.uptimeMillis());
        postOnAnimationDelayed(() -> showPending(seq, generation), delay);
    }

    private void showPending(int seq, long generation) {
        if (generation != mPlayGeneration || seq != mPendingSeq) return;
        mShownSlot = mPendingSlot;
        mFrameDrawable.setBitmap(mBuffers[mShownSlot]);
        mPendingSeq = mNextSeq;
        mPendingSlot = mNextSlot;
        mNextSeq = -1;
        mNextSlot = -1;
        if (mPendingSeq >= 0) scheduleShow(mPendingSeq, generation);
        decodeNext(generation);
    }

    // Frames ship without a density qualifier; decode them at their own size, as
    // AnimationDrawable did, instead of scaling them up to the display density.
    private static Bitmap decode(Resources resources, int id, Bitmap reuse) {
        final BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        options.inMutable = true;
        options.inBitmap = reuse;
        try {
            return BitmapFactory.decodeResource(resources, id, options);
        } catch (IllegalArgumentException e) {
            options.inBitmap = null;
            return BitmapFactory.decodeResource(resources, id, options);
        }
    }

    private static final class Frames {
        final Resources resources;
        final int[] ids;
        final int[] durations;
        final boolean oneShot;

        Frames(Resources resources, ArrayList<int[]> items, boolean oneShot) {
            this.resources = resources;
            this.oneShot = oneShot;
            ids = new int[items.size()];
            durations = new int[items.size()];
            for (int i = 0; i < ids.length; i++) {
                ids[i] = items.get(i)[0];
                durations[i] = items.get(i)[1];
            }
        }
    }

    private static final class FrameDrawable extends Drawable {
        private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private Bitmap mBitmap;

        void setBitmap(Bitmap bitmap) {
            mBitmap = bitmap;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            if (mBitmap != null) {
                canvas.drawBitmap(mBitmap, null, getBounds(), mPaint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            mPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            mPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private float getDisplayFactor() {
        return DisplayUtils.getScaleFactor(mContext);
    }

    // Centers the animation on the sensor. Sensor props are in native resolution.
    public void updatePosition() {
        final float scaleFactor = getDisplayFactor();
        final int centerX = (int) (mProps.getLocation().sensorLocationX * scaleFactor);
        final int centerY = (int) (mProps.getLocation().sensorLocationY * scaleFactor);
        mAnimParams.x = centerX - mAnimationSize / 2;
        mAnimParams.y = centerY - mAnimationSize / 2 + mAnimationOffset;
        if (DEBUG) {
            Log.d(LOG_TAG, "updatePosition: center=" + centerX + "," + centerY
                    + ", scaleFactor=" + scaleFactor + ", mAnimationOffset=" + mAnimationOffset);
        }
    }

    public void show() {
        if (mDestroyed || !mIsKeyguard) return;

        mAnimationRequested = true;
        if (mFrames == null) return;

        if (mShowing && !isAttachedToWindow()) {
            mShowing = false;
        }

        if (mShowing && isAttachedToWindow()) {
            return;
        }

        try {
            if (!isAttachedToWindow()) {
                mWindowManager.addView(this, mAnimParams);
            } else {
                mWindowManager.updateViewLayout(this, mAnimParams);
            }

            mShowing = true;
            startFrames();
        } catch (RuntimeException e) {
            mShowing = false;
            Log.e(LOG_TAG, "Error adding animation window", e);
        }
    }

    public void hide() {
        mAnimationRequested = false;
        try {
            stopFrames();

            if (isAttachedToWindow()) {
                mWindowManager.removeViewImmediate(this);
            }
        } catch (RuntimeException e) {
            Log.e(LOG_TAG, "Error removing animation window", e);
        }

        mShowing = false;
    }

    public void removeAnimation() {
        hide();
        Arrays.fill(mBuffers, null);
        if (mAnimationAdded) {
            mKeyguardStateController.removeCallback(keyguardStateCallback);
            mAnimationAdded = false;
        }
    }

    public void setIsKeyguard(boolean isKeyguard) {
        if (mDestroyed) return;
        mIsKeyguard = isKeyguard;
        if (mIsKeyguard) {
            addAnimation();
        } else {
            removeAnimation();
        }
    }

    public void onSettingsChanged() {
        if (mDestroyed) return;
        updateAnimationStyle();
        updateAnimationDimensions();
    }

    public void onConfigurationChanged(FingerprintSensorPropertiesInternal props) {
        if (mDestroyed) return;
        mProps = props;
        final Resources resources = mContext.getResources();
        final int changes = mAnimationConfiguration.updateFrom(resources.getConfiguration());
        mDefaultAnimationSize = resources.getDimensionPixelSize(R.dimen.udfps_animation_size);
        mDefaultAnimationOffset = resources.getDimensionPixelSize(R.dimen.udfps_animation_offset);
        updateAnimationDimensions();
        if ((changes & (ActivityInfo.CONFIG_UI_MODE
                | ActivityInfo.CONFIG_ASSETS_PATHS)) != 0) {
            mReloadAnimation = true;
            updateAnimationStyle();
        }
    }

    public void destroy() {
        if (mDestroyed) return;
        mDestroyed = true;
        ++mAnimationLoadGeneration;
        mAnimationLoading = false;
        removeAnimation();
        mContext.getContentResolver().unregisterContentObserver(mSettingsObserver);
        mContext.unregisterReceiver(mIntentReceiver);
        setBackground(null);
        mFrames = null;
    }
}
