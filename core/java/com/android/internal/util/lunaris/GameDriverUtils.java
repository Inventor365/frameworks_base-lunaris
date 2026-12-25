/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.util.lunaris;

import android.content.ContentResolver;
import android.provider.Settings;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

public final class GameDriverUtils {
    public static final File DRIVER_DIR = new File("/data/misc/gamedrivers");

    private static final String DRIVER_ID_PATTERN = "[a-z0-9]+";
    private static final String PACKAGE_PATTERN = "[a-zA-Z0-9_.]+";

    private GameDriverUtils() {}

    public static boolean isValidDriverId(String driverId) {
        return driverId != null && driverId.matches(DRIVER_ID_PATTERN);
    }

    public static String getDriverPath(String assignments, String packageName) {
        final String driverId = parse(assignments).get(packageName);
        return driverId != null ? new File(DRIVER_DIR, driverId).getAbsolutePath() : null;
    }

    public static String getDriver(ContentResolver resolver, String packageName) {
        return read(resolver).get(packageName);
    }

    public static void setDriver(ContentResolver resolver, String packageName, String driverId) {
        final Map<String, String> assignments = read(resolver);
        final boolean changed;
        if (driverId == null) {
            changed = assignments.remove(packageName) != null;
        } else {
            changed = !driverId.equals(assignments.put(packageName, driverId));
        }
        if (changed) {
            write(resolver, assignments);
        }
    }

    public static void clearDriver(ContentResolver resolver, String driverId) {
        final Map<String, String> assignments = read(resolver);
        if (assignments.values().removeIf(driverId::equals)) {
            write(resolver, assignments);
        }
    }

    private static Map<String, String> read(ContentResolver resolver) {
        return parse(Settings.Global.getString(resolver, Settings.Global.GAME_VULKAN_DRIVERS));
    }

    private static void write(ContentResolver resolver, Map<String, String> assignments) {
        final StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : assignments.entrySet()) {
            if (builder.length() > 0) {
                builder.append(';');
            }
            builder.append(entry.getKey()).append('=').append(entry.getValue());
        }
        Settings.Global.putString(resolver, Settings.Global.GAME_VULKAN_DRIVERS,
                builder.toString());
    }

    private static Map<String, String> parse(String raw) {
        final Map<String, String> assignments = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return assignments;
        }
        for (String entry : raw.split(";")) {
            final String[] parts = entry.split("=", 2);
            if (parts.length == 2 && parts[0].matches(PACKAGE_PATTERN)
                    && isValidDriverId(parts[1])) {
                assignments.put(parts[0], parts[1]);
            }
        }
        return assignments;
    }
}
