/*
 * Copyright (C) 2024-2026 Lunaris AOSP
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

package com.android.server.power;

import android.hardware.power.IPower;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManagerInternal;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.util.ArraySet;
import android.util.Slog;

import google.hardware.power.extension.pixel.IPowerExt;

import java.io.PrintWriter;

final class NamedPowerBoosts {
    private static final String TAG = "NamedPowerBoosts";
    private static final String POWER_HAL_INSTANCE = IPower.DESCRIPTOR + "/default";
    private static final int MAX_CONNECT_ATTEMPTS = 5;
    private static final long CONNECT_RETRY_DELAY_MS = 1000;
    private static final int CANCEL_BOOST = -1;

    private static final String[] KNOWN_BOOSTS = {
            PowerManagerInternal.NAMED_BOOST_COLD_LAUNCH,
            PowerManagerInternal.NAMED_BOOST_FLING,
            PowerManagerInternal.NAMED_BOOST_INSTALL,
            PowerManagerInternal.NAMED_BOOST_IME_OPEN,
    };

    private record Connection(IPowerExt service, ArraySet<String> supported) {}

    private final Handler mHandler;
    private final IBinder.DeathRecipient mDeathRecipient = this::onPowerHalDied;
    private volatile Connection mConnection;
    private int mConnectAttempts;

    NamedPowerBoosts(Handler handler) {
        mHandler = handler;
    }

    void systemReady() {
        mHandler.post(this::connect);
    }

    void boost(String name, int durationMs) {
        if (durationMs > 0) {
            send(name, durationMs);
        }
    }

    void cancel(String name) {
        send(name, CANCEL_BOOST);
    }

    private void send(String name, int durationMs) {
        final Connection connection = mConnection;
        if (connection == null || !connection.supported().contains(name)) {
            return;
        }
        try {
            connection.service().setBoost(name, durationMs);
        } catch (RemoteException e) {
            Slog.w(TAG, "Unable to send " + name, e);
        }
    }

    private void onPowerHalDied() {
        mHandler.post(() -> {
            mConnection = null;
            mConnectAttempts = 0;
            scheduleRetry();
        });
    }

    private void scheduleRetry() {
        if (++mConnectAttempts <= MAX_CONNECT_ATTEMPTS) {
            mHandler.postDelayed(this::connect, CONNECT_RETRY_DELAY_MS);
        }
    }

    private void connect() {
        final IBinder powerHal = ServiceManager.checkService(POWER_HAL_INSTANCE);
        if (powerHal == null) {
            scheduleRetry();
            return;
        }
        try {
            final IBinder extension = powerHal.getExtension();
            if (extension == null
                    || !IPowerExt.DESCRIPTOR.equals(extension.getInterfaceDescriptor())) {
                Slog.i(TAG, "Power HAL has no named boost extension");
                return;
            }
            final IPowerExt service = IPowerExt.Stub.asInterface(extension);
            final ArraySet<String> supported = new ArraySet<>();
            for (String name : KNOWN_BOOSTS) {
                if (service.isBoostSupported(name)) {
                    supported.add(name);
                }
            }
            extension.linkToDeath(mDeathRecipient, 0);
            mConnection = new Connection(service, supported);
            Slog.i(TAG, "Supported named boosts: " + supported);
        } catch (RemoteException | RuntimeException e) {
            Slog.w(TAG, "Unable to connect to the power HAL extension", e);
            scheduleRetry();
        }
    }

    void dump(PrintWriter pw) {
        final Connection connection = mConnection;
        pw.println("  mNamedPowerBoosts="
                + (connection == null ? "unavailable" : connection.supported()));
    }
}
