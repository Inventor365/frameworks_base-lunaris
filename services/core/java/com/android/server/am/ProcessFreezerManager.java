/* Copyright (c) 2024 Qualcomm Innovation Center, Inc. All rights reserved.
 * SPDX-License-Identifier: BSD-3-Clause-Clear
 */

package com.android.server.am;

import static android.os.Process.THREAD_PRIORITY_TOP_APP_BOOST;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Trace;
import android.provider.Settings;
import android.util.Slog;
import android.util.SparseArray;
import android.util.SparseBooleanArray;

import com.android.internal.annotations.GuardedBy;
import com.android.internal.os.BackgroundThread;
import com.android.server.ServiceThread;
import com.android.server.am.psc.ProcessRecordInternal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public class ProcessFreezerManager {
    private static volatile ProcessFreezerManager mInstance;
    private static final String TAG = "ProcessFreezerManager";
    private static final long DEFAULT_LAUNCH_TIMEOUT = 2000;
    private static final long DEFAULT_DELAY_UNFREEZER_TIMEOUT = 1000;
    private static final int DEFAULT_FREEZE_ADJ_THRESHOLD = ProcessList.CACHED_APP_MIN_ADJ;
    private static final int FROZEN_AND_UPDATE_PROCESS_MSG = 1;
    private static final int REPORT_UNFREEZE_PROCESS_MSG = 2;
    private static final int UNFREEZE_ALL_REMAINING_MSG = 3;

    public static final int FIRST_LAUNCH_FREEZE = 0;
    public static final int WARM_LAUNCH_FREEZE = 1;
    public static final int COLD_LAUNCH_FREEZE = 2;

    public static final int COMPLETE_LAUNCH_UNFREEZE = 0;
    public static final int INTERRUPT_LAUNCH_UNFREEZE = 1;
    public static final int TIMEOUT_LAUNCH_UNFREEZE = 2;
    public static final int REMOVE_PROCESS_UNFREEZE = 3;
    public static final int CROSS_LAUNCH_UNFREEZE = 4;
    public static final int DEPEND_LAUNCH_UNFREEZE = 5;

    private volatile Freezer mFreezer = null;
    private volatile Object mFreezerLock = new Object();
    private final Object mLock = new Object();

    @GuardedBy("mLock")
    private Handler mFreezerManagerHandler;

    private static volatile int mFreezeAdjThreshold = DEFAULT_FREEZE_ADJ_THRESHOLD;
    private static volatile long mLaunchTimeout = DEFAULT_LAUNCH_TIMEOUT;
    private static volatile long mDelayUnfreezeTimeout = DEFAULT_DELAY_UNFREEZER_TIMEOUT;
    private static volatile boolean mUseDebug = false;
    private volatile boolean mUseFreezerManager = false;
    private volatile boolean mHasActiveState = false;

    public static ProcessFreezerManager getInstance() {
        if (mInstance == null) {
            synchronized (ProcessFreezerManager.class) {
                if (mInstance == null) {
                    mInstance = new ProcessFreezerManager();
                }
            }
        }
        return mInstance;
    }

    public void init(Context context, Freezer freezer, Object freezerLock) {
        mFreezer = freezer;
        if (freezerLock != null) {
            mFreezerLock = freezerLock;
        }
        final ContentResolver resolver = context.getContentResolver();
        final Handler observerHandler = BackgroundThread.getHandler();
        final ContentObserver observer = new ContentObserver(observerHandler) {
            @Override
            public void onChange(boolean selfChange) {
                updateEnabled(resolver);
            }
        };
        resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.LAUNCH_FREEZER_ENABLED), false, observer);
        resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.CACHED_APPS_FREEZER_ENABLED),
                false, observer);
        observerHandler.post(() -> updateEnabled(resolver));
    }

    private void updateEnabled(ContentResolver resolver) {
        final Freezer freezer = mFreezer;
        final String cachedAppsFreezer = Settings.Global.getString(resolver,
                Settings.Global.CACHED_APPS_FREEZER_ENABLED);
        final boolean enabled = freezer != null
                && freezer.isFreezerSupported()
                && !"disabled".equals(cachedAppsFreezer)
                && Settings.Global.getInt(resolver,
                        Settings.Global.LAUNCH_FREEZER_ENABLED, 0) != 0;

        synchronized (mLock) {
            mUseFreezerManager = enabled;
            if (enabled) {
                ensureHandlerLocked();
            } else if (mFreezerManagerHandler != null) {
                mFreezerManagerHandler.removeMessages(FROZEN_AND_UPDATE_PROCESS_MSG);
                startUnfreezeAllLocked();
                if (mFrozenPids.size() > 0) {
                    mFreezerManagerHandler.sendEmptyMessage(UNFREEZE_ALL_REMAINING_MSG);
                }
            }
        }
    }

    @GuardedBy("mLock")
    private Handler ensureHandlerLocked() {
        if (mFreezerManagerHandler == null) {
            mFreezerManagerHandler = new Handler(createAndStartFreezeThread().getLooper(), msg -> {
                switch (msg.what) {
                    case FROZEN_AND_UPDATE_PROCESS_MSG: {
                        final int freezeReason = msg.arg1;
                        final String packageName = (String) msg.obj;
                        handleFreezeProcesses(packageName, freezeReason);
                    } break;
                    case REPORT_UNFREEZE_PROCESS_MSG: {
                        final int unfreezeReason = msg.arg1;
                        final String packageName = (String) msg.obj;
                        handleUnfreezeProcesses(packageName, unfreezeReason);
                    } break;
                    case UNFREEZE_ALL_REMAINING_MSG: {
                        handleUnfreezeAllRemaining();
                    } break;
                    default:
                        return true;
                }
                return true;
            });
        }
        return mFreezerManagerHandler;
    }

    private static String getFreezeReason(int freezeReason) {
        switch (freezeReason) {
            case FIRST_LAUNCH_FREEZE:
                return "First launch";
            case WARM_LAUNCH_FREEZE:
                return "Warm launch";
            case COLD_LAUNCH_FREEZE:
                return "Cold launch";
            default:
                return "Unknown";
        }
    }

    private static String getUnfreezeReason(int unfreezeReason) {
        switch (unfreezeReason) {
            case COMPLETE_LAUNCH_UNFREEZE:
                return "Complete launch";
            case INTERRUPT_LAUNCH_UNFREEZE:
                return "Interrupt launch";
            case TIMEOUT_LAUNCH_UNFREEZE:
                return "Launch timeout";
            case REMOVE_PROCESS_UNFREEZE:
                return "Remove main process";
            case CROSS_LAUNCH_UNFREEZE:
                return "Cross launch process";
            case DEPEND_LAUNCH_UNFREEZE:
                return "Dependent launch";
            default:
                return "Unknown";
        }
    }

    private static ServiceThread createAndStartFreezeThread() {
        final ServiceThread freezerManagerThread = new ServiceThread(
                "FreezerManagerThread", THREAD_PRIORITY_TOP_APP_BOOST, true);
        freezerManagerThread.start();
        return freezerManagerThread;
    }

    private ProcessFreezerManager() {
    }

    private void handleFreezeProcesses(String packageName, int freezeReason) {
        if (!mUseFreezerManager || packageName == null) {
            return;
        }
        final int[] pids;
        final ProcessRecord[] apps;
        synchronized (mLock) {
            if (!mUseFreezerManager) {
                return;
            }
            final SparseArray<ProcessRecord> needFreezeProcesses =
                    mPackagesSelfLocked.get(packageName);
            if (needFreezeProcesses == null || needFreezeProcesses.size() == 0) {
                if (mUseDebug) {
                    Slog.d(TAG, "freeze object is null or empty for " + packageName);
                }
                return;
            }
            final int size = needFreezeProcesses.size();
            pids = new int[size];
            apps = new ProcessRecord[size];
            for (int i = 0; i < size; i++) {
                pids[i] = needFreezeProcesses.keyAt(i);
                apps[i] = needFreezeProcesses.valueAt(i);
            }
        }

        if (mUseDebug) {
            String freezeReasonStr = getFreezeReason(freezeReason);
            Slog.d(TAG, "# start freeze processes which adj >= " + mFreezeAdjThreshold
                    + " for " + packageName + ", reason: " + freezeReasonStr);
            Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER,
                    "start freeze processes which adj >= " + mFreezeAdjThreshold
                    + " for " + packageName + ", reason: " + freezeReasonStr);
        }

        int frozenCount = 0;
        for (int i = 0; i < pids.length; i++) {
            if (freezeProcess(packageName, pids[i], apps[i])) {
                frozenCount++;
            }
        }

        if (mUseDebug) {
            Slog.d(TAG, "# number of processes frozen is " + frozenCount
                    + " for " + packageName);
            Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
        }
    }

    private void handleUnfreezeProcesses(String packageName, int unfreezeReason) {
        if (packageName == null) {
            return;
        }
        final int[] pids;
        final ProcessRecord[] apps;
        synchronized (mLock) {
            mProcessFreezeRecordLocked.remove(packageName);
            final SparseArray<ProcessRecord> needUnfreezeProcesses =
                    mPackagesSelfLocked.get(packageName);
            if (needUnfreezeProcesses == null) {
                updateActiveStateLocked();
                if (mUseDebug) {
                    Slog.d(TAG, "Already triggered unfreeze for " + packageName);
                }
                return;
            }
            final int size = needUnfreezeProcesses.size();
            pids = new int[size];
            apps = new ProcessRecord[size];
            for (int i = 0; i < size; i++) {
                pids[i] = needUnfreezeProcesses.keyAt(i);
                apps[i] = needUnfreezeProcesses.valueAt(i);
            }
            needUnfreezeProcesses.clear();
            mPackagesSelfLocked.remove(packageName);
            updateActiveStateLocked();
        }

        if (mUseDebug) {
            String unfreezeReasonStr = getUnfreezeReason(unfreezeReason);
            Slog.d(TAG, "= start unfreeze processes for " + packageName
                    + ", reason: " + unfreezeReasonStr);
            Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER,
                    "start unfreeze processes for " + packageName
                    + ", reason: " + unfreezeReasonStr);
        }

        int unfrozenCount = 0;
        for (int i = 0; i < pids.length; i++) {
            if (unFreezeTrackedProcess(pids[i], apps[i])) {
                unfrozenCount++;
            }
        }

        if (mUseDebug) {
            Slog.d(TAG, "= number of processes unfrozen is " + unfrozenCount
                    + " for " + packageName);
            Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
        }
    }

    private void handleUnfreezeAllRemaining() {
        final int[] pids;
        final ProcessRecord[] apps;
        synchronized (mLock) {
            final int size = mFrozenPids.size();
            if (size == 0) {
                updateActiveStateLocked();
                return;
            }
            pids = new int[size];
            apps = new ProcessRecord[size];
            for (int i = 0; i < size; i++) {
                pids[i] = mFrozenPids.keyAt(i);
                apps[i] = mFrozenPids.valueAt(i);
            }
        }
        for (int i = 0; i < pids.length; i++) {
            unFreezeTrackedProcess(pids[i], apps[i]);
        }
    }

    final PidMap mPidsSelfLocked = new PidMap();
    static final class PidMap {
        private final SparseArray<ProcessRecord> mPidMap = new SparseArray<>();

        ProcessRecord get(int pid) {
            return mPidMap.get(pid);
        }

        int size() {
            return mPidMap.size();
        }

        ProcessRecord valueAt(int index) {
            return mPidMap.valueAt(index);
        }

        int keyAt(int index) {
            return mPidMap.keyAt(index);
        }

        int indexOfKey(int key) {
            return mPidMap.indexOfKey(key);
        }

        void doAddInternal(int pid, ProcessRecord app) {
            mPidMap.put(pid, app);
        }

        boolean doRemoveInternal(int pid, ProcessRecord app) {
            final ProcessRecord existingApp = mPidMap.get(pid);
            if (existingApp != null && existingApp.getStartSeq() == app.getStartSeq()) {
                mPidMap.remove(pid);
                return true;
            }
            return false;
        }
    }

    void addPidLocked(ProcessRecord app) {
        synchronized (mPidsSelfLocked) {
            mPidsSelfLocked.doAddInternal(app.getPid(), app);
        }
    }

    boolean removePidLocked(int pid, ProcessRecord app) {
        final boolean removed;
        synchronized (mPidsSelfLocked) {
            removed = mPidsSelfLocked.doRemoveInternal(pid, app);
        }
        if (removed && mHasActiveState) {
            synchronized (mLock) {
                removePidFromAllPackagesLocked(pid, app);
                if (mFrozenPids.get(pid) == app) {
                    mFrozenPids.remove(pid);
                }
                updateActiveStateLocked();
            }
        }
        return removed;
    }

    private SparseArray<ProcessRecord> findNeedFreezeProcessesLocked(String packageName) {
        SparseArray<ProcessRecord> needFreezeProcesses = new SparseArray<>();
        synchronized (mPidsSelfLocked) {
            for (int i = 0; i < mPidsSelfLocked.size(); i++) {
                final ProcessRecord app = mPidsSelfLocked.valueAt(i);
                final int pid = app.getPid();
                if (pid <= 0 || app.getCurAdj() < mFreezeAdjThreshold) {
                    continue;
                }
                final ApplicationInfo info = app.info;
                if (info != null && packageName.equals(info.packageName)) {
                    continue;
                }
                needFreezeProcesses.put(pid, app);
            }
        }
        return needFreezeProcesses;
    }

    @GuardedBy("mLock")
    private final PackageMap mPackagesSelfLocked = new PackageMap();
    static final class PackageMap {
        private final Map<String, SparseArray<ProcessRecord>> mPackageMap = new HashMap<>();

        SparseArray<ProcessRecord> get(String packageName) {
            return mPackageMap.get(packageName);
        }

        boolean contains(String packageName) {
            return mPackageMap.containsKey(packageName);
        }

        int size() {
            return mPackageMap.size();
        }

        ArrayList<String> getAllKeys() {
            return new ArrayList<>(mPackageMap.keySet());
        }

        void put(String packageName, SparseArray<ProcessRecord> pidList) {
            mPackageMap.put(packageName, pidList);
        }

        boolean remove(String packageName) {
            return mPackageMap.remove(packageName) != null;
        }
    }

    @GuardedBy("mLock")
    private final Map<String, Integer> mProcessFreezeRecordLocked = new HashMap<>();

    @GuardedBy("mLock")
    private final SparseArray<ProcessRecord> mFrozenPids = new SparseArray<>();

    @GuardedBy("mLock")
    private final SparseBooleanArray mSystemFreezingPids = new SparseBooleanArray();

    @GuardedBy("mLock")
    private void updateActiveStateLocked() {
        mHasActiveState = mFrozenPids.size() > 0 || mPackagesSelfLocked.size() > 0;
    }

    @GuardedBy("mLock")
    private void removePidFromAllPackagesLocked(int pid) {
        for (SparseArray<ProcessRecord> freezeList : mPackagesSelfLocked.mPackageMap.values()) {
            freezeList.remove(pid);
        }
    }

    @GuardedBy("mLock")
    private void removePidFromAllPackagesLocked(int pid, ProcessRecord app) {
        for (SparseArray<ProcessRecord> freezeList : mPackagesSelfLocked.mPackageMap.values()) {
            if (freezeList.get(pid) == app) {
                freezeList.remove(pid);
            }
        }
    }

    boolean onSystemFreezeStart(ProcessRecord app) {
        if ((!mUseFreezerManager && !mHasActiveState) || app == null) {
            return false;
        }
        final int pid = app.getPid();
        if (pid <= 0) {
            return false;
        }
        synchronized (mFreezerLock) {
            final ProcessRecord frozenApp;
            synchronized (mLock) {
                mSystemFreezingPids.put(pid, true);
                removePidFromAllPackagesLocked(pid);
                frozenApp = mFrozenPids.get(pid);
                if (frozenApp != null) {
                    mFrozenPids.remove(pid);
                }
                updateActiveStateLocked();
            }
            if (frozenApp != null) {
                unFreezeProcessLocked(frozenApp, pid);
            }
        }
        return true;
    }

    void onSystemFreezeEnd(int pid) {
        if (pid <= 0) {
            return;
        }
        synchronized (mLock) {
            mSystemFreezingPids.delete(pid);
        }
    }

    void unfreezeProcessIfFrozenLocked(ProcessRecord app) {
        if (!mHasActiveState || app == null) {
            return;
        }
        final int pid = app.getPid();
        if (pid <= 0) {
            return;
        }
        final ProcessRecord frozenApp;
        synchronized (mLock) {
            removePidFromAllPackagesLocked(pid);
            frozenApp = mFrozenPids.get(pid);
            if (frozenApp != null) {
                mFrozenPids.remove(pid);
            }
            updateActiveStateLocked();
        }
        if (frozenApp != null) {
            unFreezeProcessLocked(frozenApp, pid);
        }
    }

    void unfreezeProcessByPidIfFrozenLocked(int pid) {
        if (!mHasActiveState || pid <= 0) {
            return;
        }
        final ProcessRecord frozenApp;
        synchronized (mLock) {
            removePidFromAllPackagesLocked(pid);
            frozenApp = mFrozenPids.get(pid);
            if (frozenApp != null) {
                mFrozenPids.remove(pid);
            }
            updateActiveStateLocked();
        }
        if (frozenApp != null) {
            unFreezeProcessLocked(frozenApp, pid);
        }
    }

    public void unfreezeProcessIfNeeded(ProcessRecordInternal app) {
        if (!mHasActiveState || app == null || app.getCurAdj() >= mFreezeAdjThreshold) {
            return;
        }
        if (!(app instanceof ProcessRecord)) {
            return;
        }
        synchronized (mFreezerLock) {
            unfreezeProcessIfFrozenLocked((ProcessRecord) app);
        }
    }

    private boolean unFreezeTrackedProcess(int pid, ProcessRecord app) {
        synchronized (mFreezerLock) {
            final ProcessRecord frozenApp;
            synchronized (mLock) {
                frozenApp = mFrozenPids.get(pid);
                if (frozenApp != app || frozenApp == null) {
                    return false;
                }
                mFrozenPids.remove(pid);
                updateActiveStateLocked();
            }
            unFreezeProcessLocked(frozenApp, pid);
            return true;
        }
    }

    @GuardedBy("mFreezerLock")
    private void unFreezeProcessLocked(ProcessRecord app, int expectedPid) {
        final Freezer freezer = mFreezer;
        if (freezer == null) return;
        final ProcessCachedOptimizerRecord opt = app.mOptRecord;
        final int pid = app.getPid();
        final int uid = app.uid;
        if (opt.isFrozen() || pid == 0 || pid != expectedPid) {
            if (mUseDebug) {
                final String logInfo = String.format(
                        "app info: uid=%d, pid=%d, adj=%d, frozen=%b, proc name=%s",
                        uid, pid, app.getCurAdj(), opt.isFrozen(), app.processName);
                Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, "skip unfreeze: " + logInfo);
                Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
                if (opt.isFrozen()) {
                    Slog.d(TAG, " *skip unfreeze: process is frozen by default freezer. "
                            + logInfo);
                } else {
                    Slog.d(TAG, " *skip unfreeze: process is dead or pid changed. " + logInfo);
                }
            }
            return;
        }

        final String logInfo = mUseDebug
                ? String.format("app info: uid=%d, pid=%d, adj=%d, frozen=%b, proc name=%s",
                        uid, pid, app.getCurAdj(), opt.isFrozen(), app.processName)
                : null;

        if (mUseDebug) {
            Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, logInfo);
            Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, "unfreeze binder: " + logInfo);
        }

        try {
            int rc = freezer.freezeBinder(pid, false, 2);
            if (rc != 0) {
                Slog.w(TAG, " *unable to unfreeze binder for pid=" + pid + " "
                        + app.processName + " rc=" + rc);
            } else if (mUseDebug) {
                Slog.d(TAG, "  unfreeze binder: " + logInfo);
            }
        } catch (RuntimeException e) {
            Slog.w(TAG, " *unable to unfreeze binder for " + pid + ": " + e);
            if (mUseDebug) {
                Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER,
                        "unable to unfreeze binder: " + logInfo);
                Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
            }
        }

        if (mUseDebug) {
            Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
            Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, "unfreeze process: " + logInfo);
        }

        try {
            freezer.setProcessFrozen(pid, uid, false);
            if (mUseDebug) {
                Slog.d(TAG, "  unfreeze process: " + logInfo);
            }
        } catch (Exception e) {
            Slog.w(TAG, " *unable to unfreeze process pid=" + pid + " "
                    + app.processName + ": " + e);
            if (mUseDebug) {
                Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER,
                        "unable to unfreeze process: " + logInfo);
                Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
            }
        }

        if (mUseDebug) {
            Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
            Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
        }
    }

    private boolean freezeProcess(String packageName, int expectedPid, ProcessRecord app) {
        final Freezer freezer = mFreezer;
        if (freezer == null) return false;
        final ProcessCachedOptimizerRecord opt = app.mOptRecord;

        synchronized (mFreezerLock) {
            synchronized (mLock) {
                if (!mUseFreezerManager || mSystemFreezingPids.get(expectedPid)) {
                    return false;
                }
                final SparseArray<ProcessRecord> freezeList = mPackagesSelfLocked.get(packageName);
                if (freezeList == null || freezeList.get(expectedPid) != app
                        || mFrozenPids.get(expectedPid) != null) {
                    return false;
                }
            }

            final int pid = app.getPid();
            final int uid = app.uid;
            final boolean skip = pid == 0
                    || pid != expectedPid
                    || opt.isFrozen()
                    || opt.shouldNotFreeze()
                    || opt.isFreezeSticky()
                    || app.getCurAdj() < mFreezeAdjThreshold;
            if (skip) {
                removePidFromPackageLocked(packageName, expectedPid);
                if (mUseDebug) {
                    final String logInfo = String.format(
                            "app info: uid=%d, pid=%d, adj=%d, frozen=%b, proc name=%s",
                            uid, pid, app.getCurAdj(), opt.isFrozen(), app.processName);
                    Slog.d(TAG, " *skip freeze: " + logInfo);
                }
                return false;
            }

            final String logInfo = mUseDebug
                    ? String.format("app info: uid=%d, pid=%d, adj=%d, frozen=%b, proc name=%s",
                            uid, pid, app.getCurAdj(), opt.isFrozen(), app.processName)
                    : null;

            boolean freezeBinderSuccess = false;
            boolean freezeProcessSuccess = false;

            if (mUseDebug) {
                Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, logInfo);
                Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, "freeze binder: " + logInfo);
            }

            try {
                int rc = freezer.freezeBinder(pid, true, 2);
                if (rc != 0) {
                    if (mUseDebug) {
                        Slog.w(TAG, " *unable to freeze binder for " + pid + ": " + rc);
                    }
                } else {
                    freezeBinderSuccess = true;
                    if (mUseDebug) {
                        Slog.d(TAG, "  freeze binder: " + logInfo);
                    }
                }
            } catch (RuntimeException e) {
                Slog.w(TAG, " *unable to freeze binder for pid=" + pid + " "
                        + app.processName + ": " + e);
                if (mUseDebug) {
                    Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER,
                            "unable to freeze binder: " + logInfo);
                    Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
                }
            }

            if (mUseDebug) {
                Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
                Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, "freeze process: " + logInfo);
            }

            if (freezeBinderSuccess) {
                try {
                    freezer.setProcessFrozen(pid, uid, true);
                    freezeProcessSuccess = true;
                    if (mUseDebug) {
                        Slog.d(TAG, "  freeze process: " + logInfo);
                    }
                } catch (RuntimeException e) {
                    Slog.w(TAG, " *unable to freeze process pid=" + pid + " "
                            + app.processName + ": " + e);
                    if (mUseDebug) {
                        Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER,
                                "unable to freeze process: " + logInfo);
                        Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
                    }
                    unFreezeProcessLocked(app, expectedPid);
                }
            } else if (mUseDebug) {
                Slog.d(TAG, " *skip freeze process: unable to freeze binder. " + logInfo);
            }

            if (mUseDebug) {
                Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
                Trace.traceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER);
            }

            if (freezeProcessSuccess) {
                synchronized (mLock) {
                    mFrozenPids.put(expectedPid, app);
                    updateActiveStateLocked();
                }
            } else {
                removePidFromPackageLocked(packageName, expectedPid);
            }
            return freezeProcessSuccess;
        }
    }

    private void removePidFromPackageLocked(String packageName, int pid) {
        synchronized (mLock) {
            final SparseArray<ProcessRecord> freezeList = mPackagesSelfLocked.get(packageName);
            if (freezeList != null) {
                freezeList.remove(pid);
            }
        }
    }

    public boolean isMainProcess(String processName) {
        return processName != null && !processName.contains(":");
    }

    public void startFreeze(String packageName, int freezeReason) {
        startFreezeInternal(packageName, freezeReason);
    }

    private void startFreezeInternal(String packageName, int freezeReason) {
        if (!mUseFreezerManager || !isMainProcess(packageName)) {
            return;
        }

        synchronized (mLock) {
            if (!mUseFreezerManager || mPackagesSelfLocked.contains(packageName)) {
                if (mUseDebug && mUseFreezerManager) {
                    Slog.d(TAG, "Already triggered freeze for " + packageName);
                }
                return;
            }
        }

        final SparseArray<ProcessRecord> needFreezeProcesses =
                findNeedFreezeProcessesLocked(packageName);

        synchronized (mLock) {
            if (!mUseFreezerManager) {
                return;
            }
            if (mPackagesSelfLocked.contains(packageName)) {
                if (mUseDebug) {
                    Slog.d(TAG, "Already triggered freeze for " + packageName);
                }
                return;
            }

            startUnfreezeAllLocked();
            if (needFreezeProcesses.size() == 0) {
                if (mUseDebug) {
                    Slog.d(TAG, "skip freeze: No proper processes to freeze for " + packageName);
                }
                return;
            }
            final Handler handler = ensureHandlerLocked();
            mProcessFreezeRecordLocked.put(packageName, freezeReason);
            mPackagesSelfLocked.put(packageName, needFreezeProcesses);
            updateActiveStateLocked();
            handler.removeEqualMessages(REPORT_UNFREEZE_PROCESS_MSG, packageName);
            handler.sendMessage(handler.obtainMessage(
                    FROZEN_AND_UPDATE_PROCESS_MSG, freezeReason, 0, packageName));
            handler.sendMessageDelayed(handler.obtainMessage(
                    REPORT_UNFREEZE_PROCESS_MSG, TIMEOUT_LAUNCH_UNFREEZE,
                    0, packageName), mLaunchTimeout);
        }
    }

    @GuardedBy("mLock")
    private void startUnfreezeAllLocked() {
        ArrayList<String> packageNameList = mPackagesSelfLocked.getAllKeys();
        for (String packageName : packageNameList) {
            startUnfreezeInternalLocked(packageName, CROSS_LAUNCH_UNFREEZE);
        }
    }

    public void startUnfreeze(ProcessRecordInternal app, int unfreezeReason) {
        if (!mHasActiveState || app == null || !isMainProcess(app.processName)) {
            return;
        }
        String packageName = app.processName;
        if (app instanceof ProcessRecord) {
            final ApplicationInfo info = ((ProcessRecord) app).info;
            if (info != null && info.packageName != null) {
                packageName = info.packageName;
            }
        }
        startUnfreeze(packageName, unfreezeReason);
    }

    public void startUnfreeze(String packageName, int unfreezeReason) {
        if (!mHasActiveState || packageName == null) {
            return;
        }
        synchronized (mLock) {
            startUnfreezeInternalLocked(packageName, unfreezeReason);
        }
    }

    @GuardedBy("mLock")
    private void startUnfreezeInternalLocked(String packageName, int unfreezeReason) {
        if (mFreezerManagerHandler == null || !mPackagesSelfLocked.contains(packageName)) {
            return;
        }

        final Integer freezeReason = mProcessFreezeRecordLocked.get(packageName);
        if (unfreezeReason == COMPLETE_LAUNCH_UNFREEZE) {
            if (freezeReason == null) {
                return;
            }
            mProcessFreezeRecordLocked.remove(packageName);
            mFreezerManagerHandler.removeEqualMessages(REPORT_UNFREEZE_PROCESS_MSG, packageName);
            if (freezeReason == WARM_LAUNCH_FREEZE) {
                mFreezerManagerHandler.sendMessage(mFreezerManagerHandler.obtainMessage(
                        REPORT_UNFREEZE_PROCESS_MSG, unfreezeReason, 0, packageName));
            } else {
                mFreezerManagerHandler.sendMessageDelayed(mFreezerManagerHandler.obtainMessage(
                        REPORT_UNFREEZE_PROCESS_MSG, unfreezeReason, 0, packageName),
                        mDelayUnfreezeTimeout);
            }
        } else {
            mProcessFreezeRecordLocked.remove(packageName);
            mFreezerManagerHandler.removeEqualMessages(FROZEN_AND_UPDATE_PROCESS_MSG, packageName);
            mFreezerManagerHandler.removeEqualMessages(REPORT_UNFREEZE_PROCESS_MSG, packageName);
            mFreezerManagerHandler.sendMessage(mFreezerManagerHandler.obtainMessage(
                    REPORT_UNFREEZE_PROCESS_MSG, unfreezeReason, 0, packageName));
        }
    }

    public boolean useFreezerManager() {
        return mUseFreezerManager;
    }

    public boolean hasActiveState() {
        return mHasActiveState;
    }
}
