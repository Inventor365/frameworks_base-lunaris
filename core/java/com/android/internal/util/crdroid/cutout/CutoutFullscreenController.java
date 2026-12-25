/**
 * Copyright (C) 2018 The LineageOS project
 * Copyright (C) 2019 The PixelExperience project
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

package com.android.internal.util.crdroid.cutout;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextUtils;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public class CutoutFullscreenController {
    private volatile Set<String> mApps = Collections.emptySet();
    private final Context mContext;
    private SettingsObserver mObserver;

    private final boolean isAvailable;

    public CutoutFullscreenController(Context context) {
        mContext = context;
        final Resources resources = mContext.getResources();

        final String displayCutout = resources.getString(
                com.android.internal.R.string.config_mainBuiltInDisplayCutout);
        isAvailable = !TextUtils.isEmpty(displayCutout);

        if (!isAvailable) {
            return;
        }

        mObserver = new SettingsObserver(new Handler(Looper.getMainLooper()));
        mObserver.observe();
    }

    public void unregister() {
        if (mObserver != null) {
            mContext.getContentResolver().unregisterContentObserver(mObserver);
            mObserver = null;
        }
    }

    public boolean isSupported() {
        return isAvailable;
    }

    public boolean shouldForceCutoutFullscreen(String packageName) {
        if (!isAvailable || TextUtils.isEmpty(packageName)) {
            return false;
        }
        final Set<String> apps = mApps;
        return !apps.isEmpty() && apps.contains(packageName);
    }

    public Set<String> getApps() {
        return new HashSet<>(mApps);
    }

    public void addApp(String packageName) {
        if (!isAvailable || TextUtils.isEmpty(packageName)) {
            return;
        }
        Set<String> updated = new HashSet<>(mApps);
        if (updated.add(packageName)) {
            setApps(updated);
            Settings.System.putStringForUser(mContext.getContentResolver(),
                    Settings.System.FORCE_FULLSCREEN_CUTOUT_APPS, String.join(",", updated),
                    UserHandle.USER_CURRENT);
        }
    }

    public void removeApp(String packageName) {
        if (!isAvailable || TextUtils.isEmpty(packageName)) {
            return;
        }
        Set<String> updated = new HashSet<>(mApps);
        if (updated.remove(packageName)) {
            setApps(updated);
            Settings.System.putStringForUser(mContext.getContentResolver(),
                    Settings.System.FORCE_FULLSCREEN_CUTOUT_APPS, String.join(",", updated),
                    UserHandle.USER_CURRENT);
        }
    }

    public void setApps(Set<String> apps) {
        if (apps == null || apps.isEmpty()) {
            mApps = Collections.emptySet();
            return;
        }
        Set<String> sanitized = new HashSet<>();
        for (String app : apps) {
            if (!TextUtils.isEmpty(app)) {
                sanitized.add(app);
            }
        }
        mApps = sanitized.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(sanitized);
    }

    class SettingsObserver extends ContentObserver {
        SettingsObserver(Handler handler) {
            super(handler);
        }

        void observe() {
            ContentResolver resolver = mContext.getContentResolver();

            resolver.registerContentObserver(Settings.System.getUriFor(
                    Settings.System.FORCE_FULLSCREEN_CUTOUT_APPS), false, this,
                    UserHandle.USER_ALL);

            update();
        }

        @Override
        public void onChange(boolean selfChange) {
            update();
        }

        public void update() {
            ContentResolver resolver = mContext.getContentResolver();

            String apps = Settings.System.getStringForUser(resolver,
                    Settings.System.FORCE_FULLSCREEN_CUTOUT_APPS,
                    UserHandle.USER_CURRENT);
            if (!TextUtils.isEmpty(apps)) {
                Set<String> parsed = new HashSet<>();
                for (String app : apps.split(",")) {
                    if (!TextUtils.isEmpty(app)) {
                        parsed.add(app);
                    }
                }
                setApps(parsed);
            } else {
                setApps(Collections.emptySet());
            }
        }
    }
}
