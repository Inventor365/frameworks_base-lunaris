/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.util.lunaris;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.ContentResolver;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The notification sound picked for a whole app, stored in
 * {@link Settings.Secure#NOTIFICATION_APP_SOUNDS} as a JSON object: package name to sound URI, with
 * an empty string for silent. An app without an entry uses its own sounds.
 *
 * @hide
 */
public final class AppNotificationSounds {
    private static final String TAG = "AppNotificationSounds";

    private AppNotificationSounds() {}

    /** The app's sound: null when none was picked, {@link Uri#EMPTY} for silent. */
    @Nullable
    public static Uri get(@Nullable ContentResolver resolver, @NonNull String pkg, int userId) {
        final String value;
        try {
            value = read(resolver, userId);
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not read the sounds for user " + userId, e);
            return null;
        }
        // Runs for every notification: skip the parsing when the app is not in there.
        if (TextUtils.isEmpty(value) || !value.contains(pkg)) return null;
        try {
            final JSONObject sounds = new JSONObject(value);
            if (!sounds.has(pkg)) return null;
            final String sound = sounds.getString(pkg);
            return sound.isEmpty() ? Uri.EMPTY : Uri.parse(sound);
        } catch (JSONException e) {
            Log.w(TAG, "Ignoring malformed sounds for user " + userId, e);
            return null;
        }
    }

    /** Null goes back to the app's own sounds, {@link Uri#EMPTY} silences the app. */
    public static boolean set(@NonNull ContentResolver resolver, @NonNull String pkg, int userId,
            @Nullable Uri sound) {
        JSONObject sounds;
        try {
            final String value = read(resolver, userId);
            sounds = TextUtils.isEmpty(value) ? new JSONObject() : new JSONObject(value);
        } catch (JSONException e) {
            sounds = new JSONObject();
        }
        try {
            if (sound == null) {
                sounds.remove(pkg);
            } else {
                sounds.put(pkg, sound.toString());
            }
        } catch (JSONException e) {
            return false;
        }
        return Settings.Secure.putStringForUser(resolver, Settings.Secure.NOTIFICATION_APP_SOUNDS,
                sounds.length() == 0 ? null : sounds.toString(), userId);
    }

    @Nullable
    private static String read(@Nullable ContentResolver resolver, int userId) {
        if (resolver == null) return null;
        return Settings.Secure.getStringForUser(
                resolver, Settings.Secure.NOTIFICATION_APP_SOUNDS, userId);
    }
}
