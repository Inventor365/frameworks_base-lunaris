/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.server.app;

import android.os.Bundle;
import android.os.FileUtils;
import android.os.ParcelFileDescriptor;
import android.os.SELinux;
import android.os.SystemProperties;
import android.util.Slog;

import com.android.internal.util.lunaris.GameDriverUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class GameDriverStore {
    private static final String TAG = "GameDriverStore";
    private static final String NAME_FILE = "name";
    private static final String TEMP_PREFIX = ".tmp-";
    private static final long MAX_DRIVER_SIZE = 64L * 1024 * 1024;
    private static final int MAX_NAME_LENGTH = 80;
    private static final int ELF_HEADER_SIZE = 20;
    private static final int DIR_MODE = 0755;
    private static final int FILE_MODE = 0644;
    private static final byte[] HAL_SYMBOL = {0, 'H', 'M', 'I', 0};

    synchronized String install(String name, ParcelFileDescriptor source) throws IOException {
        final String libraryName = getLibraryName();
        if (libraryName == null) {
            throw new IOException("Vulkan driver name is not defined");
        }
        prepareDirectory();

        String driverId = Long.toString(System.currentTimeMillis(), Character.MAX_RADIX);
        while (new File(GameDriverUtils.DRIVER_DIR, driverId).exists()) {
            driverId += "0";
        }
        final File tempDir = new File(GameDriverUtils.DRIVER_DIR, TEMP_PREFIX + driverId);
        try {
            createDirectory(tempDir);
            final File library = new File(tempDir, libraryName);
            try (InputStream in = new FileInputStream(source.getFileDescriptor())) {
                copyDriver(in, library);
            }
            final File nameFile = new File(tempDir, NAME_FILE);
            try (FileOutputStream out = new FileOutputStream(nameFile)) {
                out.write(sanitizeName(name).getBytes(StandardCharsets.UTF_8));
                FileUtils.sync(out);
            }
            FileUtils.setPermissions(nameFile, FILE_MODE, -1, -1);
            if (!tempDir.renameTo(new File(GameDriverUtils.DRIVER_DIR, driverId))) {
                throw new IOException("Unable to store driver");
            }
        } finally {
            FileUtils.deleteContentsAndDir(tempDir);
        }
        Slog.i(TAG, "Installed game driver " + driverId);
        return driverId;
    }

    synchronized boolean remove(String driverId) {
        final File dir = new File(GameDriverUtils.DRIVER_DIR, driverId);
        return !dir.exists() || FileUtils.deleteContentsAndDir(dir);
    }

    synchronized Bundle list() {
        final Bundle drivers = new Bundle();
        final File[] dirs = GameDriverUtils.DRIVER_DIR.listFiles(File::isDirectory);
        if (dirs == null) {
            return drivers;
        }
        for (File dir : dirs) {
            final String driverId = dir.getName();
            if (!GameDriverUtils.isValidDriverId(driverId)) {
                continue;
            }
            try {
                drivers.putString(driverId,
                        FileUtils.readTextFile(new File(dir, NAME_FILE), 0, null));
            } catch (IOException e) {
                drivers.putString(driverId, driverId);
            }
        }
        return drivers;
    }

    private static String getLibraryName() {
        String name = SystemProperties.get("ro.hardware.vulkan");
        if (name.isEmpty()) {
            name = SystemProperties.get("ro.board.platform");
        }
        return name.isEmpty() ? null : "vulkan." + name + ".so";
    }

    private static void prepareDirectory() throws IOException {
        final File root = GameDriverUtils.DRIVER_DIR;
        if (!root.isDirectory()) {
            createDirectory(root);
        }
        if (!SELinux.restorecon(root)) {
            throw new IOException("Unable to label " + root);
        }
        final File[] leftovers = root.listFiles((dir, name) -> name.startsWith(TEMP_PREFIX));
        if (leftovers != null) {
            for (File leftover : leftovers) {
                FileUtils.deleteContentsAndDir(leftover);
            }
        }
    }

    private static void createDirectory(File dir) throws IOException {
        if (!dir.mkdir() || FileUtils.setPermissions(dir, DIR_MODE, -1, -1) != 0) {
            throw new IOException("Unable to create " + dir);
        }
    }

    private static void copyDriver(InputStream in, File target) throws IOException {
        final byte[] header = in.readNBytes(ELF_HEADER_SIZE);
        if (!isArm64Library(header)) {
            throw new IllegalArgumentException("Not an arm64 library");
        }
        boolean hasHalSymbol = false;
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(header);
            final byte[] buffer = new byte[64 * 1024];
            long total = header.length;
            int matched = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_DRIVER_SIZE) {
                    throw new IllegalArgumentException("Driver is too large");
                }
                for (int i = 0; i < read && !hasHalSymbol; i++) {
                    if (buffer[i] == HAL_SYMBOL[matched]) {
                        matched++;
                        hasHalSymbol = matched == HAL_SYMBOL.length;
                    } else {
                        matched = buffer[i] == 0 ? 1 : 0;
                    }
                }
                out.write(buffer, 0, read);
            }
            FileUtils.sync(out);
        }
        if (!hasHalSymbol) {
            throw new IllegalArgumentException("Not an Android Vulkan driver");
        }
        if (FileUtils.setPermissions(target, FILE_MODE, -1, -1) != 0) {
            throw new IOException("Unable to set permissions on " + target);
        }
    }

    private static boolean isArm64Library(byte[] header) {
        return header.length == ELF_HEADER_SIZE
                && header[0] == 0x7f && header[1] == 'E' && header[2] == 'L' && header[3] == 'F'
                && header[4] == 2 && header[5] == 1
                && header[16] == 3 && header[17] == 0
                && (header[18] & 0xff) == 183 && header[19] == 0;
    }

    private static String sanitizeName(String name) {
        final String clean = name == null ? "" : name.replaceAll("\\p{Cntrl}", " ").trim();
        if (clean.isEmpty()) {
            return "Vulkan driver";
        }
        return clean.length() > MAX_NAME_LENGTH ? clean.substring(0, MAX_NAME_LENGTH) : clean;
    }
}
