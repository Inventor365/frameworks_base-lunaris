/*
 * Copyright (C) 2026 VoltageOS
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

package com.android.systemui.doze;

import android.app.AlarmManager;
import android.hardware.display.AmbientDisplayConfiguration;
import android.os.Handler;

import com.android.systemui.dagger.qualifiers.Main;
import com.android.systemui.doze.dagger.DozeScope;
import com.android.systemui.settings.UserTracker;
import com.android.systemui.statusbar.phone.DozeParameters;
import com.android.systemui.statusbar.policy.BatteryController;
import com.android.systemui.statusbar.policy.BatteryController.BatteryStateChangeCallback;
import com.android.systemui.util.AlarmTimeout;

import javax.inject.Inject;

@DozeScope
public class DozeChargingController implements DozeMachine.Part {
    private static final String TAG = "DozeCharging";
    private static final long UNPLUG_DELAY_MS = 1000;

    private final AmbientDisplayConfiguration mConfig;
    private final UserTracker mUserTracker;
    private final DozeParameters mDozeParameters;
    private final BatteryController mBatteryController;
    private final AlarmTimeout mUnplugTimeout;

    private DozeMachine mMachine;
    private boolean mPluggedIn;

    private final BatteryStateChangeCallback mBatteryCallback = new BatteryStateChangeCallback() {
        @Override
        public void onBatteryLevelChanged(int level, boolean pluggedIn, boolean charging) {
            if (mPluggedIn == pluggedIn) {
                return;
            }
            mPluggedIn = pluggedIn;
            if (pluggedIn) {
                mUnplugTimeout.cancel();
            } else {
                mUnplugTimeout.schedule(UNPLUG_DELAY_MS,
                        AlarmTimeout.MODE_RESCHEDULE_IF_SCHEDULED);
            }
        }
    };

    @Inject
    DozeChargingController(
            AmbientDisplayConfiguration config,
            UserTracker userTracker,
            DozeParameters dozeParameters,
            BatteryController batteryController,
            @Main Handler handler,
            AlarmManager alarmManager) {
        mConfig = config;
        mUserTracker = userTracker;
        mDozeParameters = dozeParameters;
        mBatteryController = batteryController;
        mUnplugTimeout = new AlarmTimeout(alarmManager, this::onUnplugTimeout, TAG, handler);
    }

    @Override
    public void setDozeMachine(DozeMachine dozeMachine) {
        mMachine = dozeMachine;
    }

    @Override
    public void transitionTo(DozeMachine.State oldState, DozeMachine.State newState) {
        switch (newState) {
            case INITIALIZED:
                mBatteryController.addCallback(mBatteryCallback);
                break;
            case FINISH:
                destroy();
                break;
            default:
        }
    }

    @Override
    public void destroy() {
        mBatteryController.removeCallback(mBatteryCallback);
        mUnplugTimeout.cancel();
    }

    private void onUnplugTimeout() {
        if (mConfig.alwaysOnEnabled(mUserTracker.getUserId())
                || mDozeParameters.isScreenOffPeekActive()) {
            return;
        }
        final DozeMachine.State state = mMachine.getState();
        if (state == DozeMachine.State.DOZE_AOD
                || state == DozeMachine.State.DOZE_AOD_PAUSING
                || state == DozeMachine.State.DOZE_AOD_PAUSED) {
            mMachine.requestState(DozeMachine.State.DOZE);
        }
    }
}
