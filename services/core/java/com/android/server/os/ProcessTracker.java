/*
 * SPDX-FileCopyrightText: 2025-2026 AxionOS
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.server.os;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.util.ArrayMap;
import android.util.Slog;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class ProcessTracker {
    private static final String TAG = "ProcessTracker";
    private static final long INTERVAL_MS = 5_000;
    private static final int MAX_SAMPLES = 360;
    private static final int MIN_SAMPLES = 12;
    private static final int MAX_ROWS = 60;
    private static final int TREND_POINTS = 24;
    private static final int MIN_GROWTH_KB = 10 * 1024;
    private static final int SPIKE_KB = 100 * 1024;
    private static final int THREAD_GROWTH = 20;
    private static final float BUSY_CPU = 50f;

    private final Context context;
    private final Map<Integer, History> histories = new ArrayMap<>();
    private HandlerThread thread;
    private Handler handler;
    private boolean active;
    private int generation;
    private int sampleCount;
    private long startedAt;
    private long lastSampleAt;
    private long previousTotal;

    private record Reading(int pid, String name, int footprintKb, int threads,
            OptimizationCpuSampler.Sample ticks) { }

    record Trend(int baselineKb, int currentKb, int growthKb, float kbPerMinute, int confidence) { }

    private static final class History {
        final String name;
        int[] footprint = new int[32];
        int[] seconds = new int[32];
        int count;
        int peakKb;
        int firstThreads;
        int threads;
        float cpu;
        double cpuSum;
        int cpuSamples;
        int busySamples;
        OptimizationCpuSampler.Sample ticks;

        History(String name) { this.name = name; }

        void add(int kb, int second) {
            if (count == footprint.length) {
                int size = Math.min(MAX_SAMPLES, count * 2);
                footprint = Arrays.copyOf(footprint, size);
                seconds = Arrays.copyOf(seconds, size);
            }
            footprint[count] = kb;
            seconds[count++] = second;
            peakKb = Math.max(peakKb, kb);
        }
    }

    ProcessTracker(Context context) { this.context = context; }

    synchronized void setEnabled(boolean enabled) {
        if (enabled == active) return;
        if (!enabled) {
            stop();
            return;
        }
        histories.clear();
        sampleCount = 0;
        previousTotal = 0;
        startedAt = SystemClock.elapsedRealtime();
        lastSampleAt = startedAt;
        active = true;
        int run = ++generation;
        thread = new HandlerThread("optimization-tracker", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> sample(run));
    }

    private void stop() {
        active = false;
        generation++;
        if (thread != null) thread.quitSafely();
        thread = null;
        handler = null;
    }

    private void sample(int run) {
        synchronized (this) { if (!active || run != generation) return; }
        ArrayList<Reading> readings = new ArrayList<>();
        long total = 0;
        try {
            total = DiagnosticsCollector.totalTicks();
            for (ActivityManager.RunningAppProcessInfo process : DiagnosticsCollector.runningProcesses(context)) {
                Reading reading = read(process);
                if (reading != null) readings.add(reading);
            }
        } catch (RuntimeException e) {
            Slog.w(TAG, "Process sample failed", e);
        }
        synchronized (this) {
            if (!active || run != generation) return;
            record(readings, total);
            if (++sampleCount >= MAX_SAMPLES) stop();
            else handler.postDelayed(() -> sample(run), INTERVAL_MS);
        }
    }

    private static Reading read(ActivityManager.RunningAppProcessInfo process) {
        String stat = DiagnosticsCollector.readQuietly("/proc/" + process.pid + "/stat");
        String status = DiagnosticsCollector.readQuietly("/proc/" + process.pid + "/status");
        if (stat == null || status == null) return null;
        long footprint = DiagnosticsCollector.statusKb(status, "VmRSS:")
                + DiagnosticsCollector.statusKb(status, "VmSwap:");
        if (footprint <= 0) return null;
        try {
            return new Reading(process.pid, process.processName, (int) footprint,
                    (int) DiagnosticsCollector.statusKb(status, "Threads:"),
                    OptimizationCpuSampler.parseProcessStat(stat));
        } catch (IllegalArgumentException e) { return null; }
    }

    private void record(ArrayList<Reading> readings, long total) {
        long totalDelta = previousTotal > 0 && total > 0 ? total - previousTotal : 0;
        previousTotal = total;
        lastSampleAt = SystemClock.elapsedRealtime();
        int second = (int) ((lastSampleAt - startedAt) / 1000);
        int cores = Runtime.getRuntime().availableProcessors();
        Set<Integer> live = new HashSet<>();
        for (Reading reading : readings) {
            live.add(reading.pid);
            History history = histories.get(reading.pid);
            if (history == null || history.ticks.startTime != reading.ticks.startTime) {
                history = new History(reading.name);
                history.firstThreads = reading.threads;
                histories.put(reading.pid, history);
            } else if (totalDelta > 0) {
                history.cpu = OptimizationCpuSampler.percent(history.ticks, reading.ticks, totalDelta, cores);
                history.cpuSum += history.cpu;
                history.cpuSamples++;
                history.busySamples = history.cpu >= BUSY_CPU ? history.busySamples + 1 : 0;
            }
            history.ticks = reading.ticks;
            history.threads = reading.threads;
            history.add(reading.footprintKb, second);
        }
        if (!live.isEmpty()) histories.keySet().retainAll(live);
    }

    synchronized Bundle snapshot() {
        Bundle result = new Bundle();
        result.putBoolean("active", active);
        result.putInt("samples", sampleCount);
        result.putInt("max_samples", MAX_SAMPLES);
        result.putInt("min_samples", MIN_SAMPLES);
        result.putLong("elapsed_ms", startedAt == 0 ? 0
                : (active ? SystemClock.elapsedRealtime() : lastSampleAt) - startedAt);
        ArrayList<Bundle> rows = new ArrayList<>();
        for (Map.Entry<Integer, History> entry : histories.entrySet()) {
            History history = entry.getValue();
            if (history.count >= MIN_SAMPLES) rows.add(row(entry.getKey(), history));
        }
        rows.sort((left, right) -> {
            int flags = Integer.compare(right.getStringArray("flags").length, left.getStringArray("flags").length);
            return flags != 0 ? flags : Integer.compare(right.getInt("growth_kb"), left.getInt("growth_kb"));
        });
        result.putInt("process_count", rows.size());
        result.putParcelableArrayList("rows",
                rows.size() <= MAX_ROWS ? rows : new ArrayList<>(rows.subList(0, MAX_ROWS)));
        return result;
    }

    private static Bundle row(int pid, History history) {
        Trend trend = analyze(history.footprint, history.seconds, history.count);
        ArrayList<String> flags = new ArrayList<>();
        boolean growing = trend.confidence >= 2 && trend.growthKb >= MIN_GROWTH_KB;
        if (growing) flags.add("memory_growth");
        long sum = 0;
        for (int i = 0; i < history.count; i++) sum += history.footprint[i];
        if (!growing && history.footprint[history.count - 1] - sum / history.count >= SPIKE_KB) {
            flags.add("memory_spike");
        }
        if (history.busySamples >= MIN_SAMPLES) flags.add("cpu_sustained");
        if (history.threads - history.firstThreads >= THREAD_GROWTH) flags.add("thread_growth");
        Bundle row = new Bundle();
        row.putInt("pid", pid);
        row.putString("name", history.name);
        row.putStringArray("flags", flags.toArray(new String[0]));
        row.putInt("baseline_kb", trend.baselineKb);
        row.putInt("current_kb", trend.currentKb);
        row.putInt("peak_kb", history.peakKb);
        row.putInt("growth_kb", trend.growthKb);
        row.putFloat("kb_per_minute", trend.kbPerMinute);
        row.putInt("confidence", trend.confidence);
        row.putFloat("cpu", history.cpu);
        row.putFloat("cpu_average", history.cpuSamples == 0 ? 0f : (float) (history.cpuSum / history.cpuSamples));
        row.putInt("threads", history.threads);
        row.putInt("threads_start", history.firstThreads);
        row.putIntArray("trend", downsample(history.footprint, history.count));
        return row;
    }

    static Trend analyze(int[] values, int[] seconds, int count) {
        if (count == 0) return new Trend(0, 0, 0, 0f, 0);
        int edge = Math.min(3, count);
        int baseline = (int) average(values, 0, edge);
        int current = (int) average(values, count - edge, count);
        int growth = current - baseline;
        int elapsed = seconds[count - 1] - seconds[0];
        float rate = elapsed > 0 ? growth * 60f / elapsed : 0f;
        if (count < MIN_SAMPLES || growth <= 0) return new Trend(baseline, current, growth, rate, 0);
        int score = 0;
        if (risesSteadily(values, count)) score += 3;
        float percent = baseline > 0 ? growth * 100f / baseline : 0f;
        score += percent > 50f ? 3 : percent > 20f ? 2 : percent > 10f ? 1 : 0;
        score += growth > 100_000 ? 2 : growth > 50_000 ? 1 : 0;
        if (count > 30) score++;
        double correlation = correlation(values, seconds, count);
        score += correlation > 0.9 ? 3 : correlation > 0.7 ? 2 : correlation > 0.5 ? 1 : 0;
        return new Trend(baseline, current, growth, rate, score >= 8 ? 3 : score >= 5 ? 2 : score >= 3 ? 1 : 0);
    }

    private static boolean risesSteadily(int[] values, int count) {
        int windows = Math.min(10, count / 3);
        int rising = 0;
        double previous = average(values, 0, count / windows);
        for (int i = 1; i < windows; i++) {
            double next = average(values, i * count / windows, (i + 1) * count / windows);
            if (next > previous) rising++;
            previous = next;
        }
        return rising >= (windows - 1) * 0.75;
    }

    private static double average(int[] values, int start, int end) {
        long sum = 0;
        for (int i = start; i < end; i++) sum += values[i];
        return (double) sum / (end - start);
    }

    private static double correlation(int[] values, int[] seconds, int count) {
        double meanValue = average(values, 0, count);
        double meanTime = average(seconds, 0, count);
        double covariance = 0;
        double valueVariance = 0;
        double timeVariance = 0;
        for (int i = 0; i < count; i++) {
            double value = values[i] - meanValue;
            double time = seconds[i] - meanTime;
            covariance += value * time;
            valueVariance += value * value;
            timeVariance += time * time;
        }
        double scale = Math.sqrt(valueVariance * timeVariance);
        return scale > 0 ? covariance / scale : 0;
    }

    static int[] downsample(int[] values, int count) {
        if (count <= TREND_POINTS) return Arrays.copyOf(values, count);
        int[] result = new int[TREND_POINTS];
        for (int i = 0; i < TREND_POINTS; i++) {
            result[i] = (int) average(values, i * count / TREND_POINTS, (i + 1) * count / TREND_POINTS);
        }
        return result;
    }
}
