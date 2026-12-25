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
import android.os.Debug;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.ArrayMap;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class DiagnosticsCollector {
    private static final long MIN_INTERVAL_MS = 900;
    private static final long MAX_WINDOW_MS = 15_000;
    private static final long THERMAL_INTERVAL_MS = 4_000;
    private static final long PSS_INTERVAL_MS = 30_000;
    private static final int MAX_TOP_PROCESSES = 8;
    private static final int MAX_THERMAL_ZONES = 40;
    private static final int MAX_THREADS = 40;
    private static final Pattern DISK = Pattern.compile("sd[a-z]+|mmcblk\\d+|nvme\\d+n\\d+|vd[a-z]+");
    private static final Pattern NON_THERMAL_ZONE =
            Pattern.compile("ibat|vbat|vph|socd|bcl|lmh-dcvs|-lvl\\d|cdev");

    private final Context context;
    private final Object systemLock = new Object();
    private final Object serverLock = new Object();
    private final Set<String> denied = new HashSet<>();

    private Bundle lastSystem;
    private long lastSystemAt;
    private Map<String, long[]> cpuTicks;
    private ArrayMap<Integer, OptimizationCpuSampler.Sample> processTicks = new ArrayMap<>();
    private long[] diskSectors;
    private Bundle thermal;
    private long thermalAt;
    private List<String[]> thermalZones;
    private List<String[]> coolingDevices;
    private Gpu gpu;
    private Bundle storageHealth;

    private Bundle lastServer;
    private long lastServerAt;
    private long serverTotalTicks;
    private ArrayMap<Integer, OptimizationCpuSampler.Sample> threadTicks = new ArrayMap<>();
    private long serverPssKb;
    private long serverPssAt;

    private static final class Gpu {
        String[] current = {};
        String[] maximum = {};
        String[] busy = {};
        String governor;
    }

    DiagnosticsCollector(Context context) { this.context = context; }

    Bundle system(String section) {
        boolean processes = "overview".equals(section) || "processor".equals(section);
        boolean cooling = "thermal".equals(section);
        synchronized (systemLock) {
            long now = SystemClock.elapsedRealtime();
            if (lastSystem != null && now - lastSystemAt < MIN_INTERVAL_MS) {
                if (processes && !lastSystem.containsKey("process_count")) collectProcesses(lastSystem, 0, 1);
                if (cooling && !lastSystem.containsKey("cooling")) collectThermal(lastSystem, now, true);
                return lastSystem.deepCopy();
            }
            long elapsed = lastSystem == null ? 0 : now - lastSystemAt;
            boolean comparable = elapsed > 0 && elapsed <= MAX_WINDOW_MS;
            Bundle b = new Bundle();
            b.putLong("timestamp", now);
            collectCpu(b, comparable, processes);
            putPressure(b, "pressure_cpu", "/proc/pressure/cpu");
            putPressure(b, "pressure_memory", "/proc/pressure/memory");
            putPressure(b, "pressure_io", "/proc/pressure/io");
            collectMemory(b);
            collectThermal(b, now, cooling);
            collectGpu(b);
            collectStorage(b, comparable ? elapsed : 0);
            lastSystem = b;
            lastSystemAt = now;
            return b.deepCopy();
        }
    }

    Bundle systemServer() {
        synchronized (serverLock) {
            long now = SystemClock.elapsedRealtime();
            if (lastServer != null && now - lastServerAt < MIN_INTERVAL_MS) return lastServer.deepCopy();
            boolean comparable = lastServer != null && now - lastServerAt <= MAX_WINDOW_MS;
            Bundle b = new Bundle();
            String status = readQuietly("/proc/self/status");
            b.putLong("rss_kb", statusKb(status, "VmRSS:"));
            b.putLong("swap_kb", statusKb(status, "VmSwap:"));
            if (serverPssAt == 0 || now - serverPssAt >= PSS_INTERVAL_MS) {
                serverPssKb = statusKb(readQuietly("/proc/self/smaps_rollup"), "Pss:");
                serverPssAt = now;
            }
            b.putLong("pss_kb", serverPssKb);
            Runtime runtime = Runtime.getRuntime();
            b.putLong("java_used_kb", (runtime.totalMemory() - runtime.freeMemory()) / 1024);
            b.putLong("java_max_kb", runtime.maxMemory() / 1024);
            b.putLong("native_kb", Debug.getNativeHeapAllocatedSize() / 1024);
            String[] descriptors = new File("/proc/self/fd").list();
            b.putInt("fd_count", descriptors == null ? 0 : descriptors.length);
            collectThreads(b, comparable);
            lastServer = b;
            lastServerAt = now;
            return b.deepCopy();
        }
    }

    private void collectCpu(Bundle b, boolean comparable, boolean processes) {
        String stat = read("/proc/stat");
        Map<String, long[]> current = new ArrayMap<>();
        if (stat != null) for (String line : stat.split("\n")) {
            if (line.startsWith("cpu")) {
                int space = line.indexOf(' ');
                if (space > 0) current.put(line.substring(0, space), parseTicks(line));
            } else if (line.startsWith("procs_running ")) {
                b.putInt("tasks_running", (int) parseLong(line.substring(14)));
            } else if (line.startsWith("procs_blocked ")) {
                b.putInt("tasks_blocked", (int) parseLong(line.substring(14)));
            }
        }
        long[] total = current.get("cpu");
        long[] previous = comparable && cpuTicks != null ? cpuTicks.get("cpu") : null;
        long totalDelta = total == null || previous == null ? 0 : sum(total) - sum(previous);
        b.putBoolean("sampled", totalDelta > 0);
        if (totalDelta > 0) {
            b.putFloat("cpu_usage", usage(previous, total));
            b.putFloat("cpu_user", share(previous, total, totalDelta, 0, 1));
            b.putFloat("cpu_system", share(previous, total, totalDelta, 2));
            b.putFloat("cpu_iowait", share(previous, total, totalDelta, 4));
            b.putFloat("cpu_irq", share(previous, total, totalDelta, 5, 6));
        }
        String load = read("/proc/loadavg");
        if (load != null) {
            String[] parts = load.trim().split("\\s+");
            if (parts.length >= 3) b.putFloatArray("load", new float[] {
                    parseFloat(parts[0]), parseFloat(parts[1]), parseFloat(parts[2])});
        }
        ArrayList<Bundle> cores = new ArrayList<>();
        int count = Runtime.getRuntime().availableProcessors();
        for (int i = 0; i < Math.max(count, coreCount(current)); i++) {
            long[] now = current.get("cpu" + i);
            long[] before = comparable && cpuTicks != null ? cpuTicks.get("cpu" + i) : null;
            String node = "/sys/devices/system/cpu/cpu" + i + "/cpufreq/";
            Bundle core = new Bundle();
            core.putInt("index", i);
            core.putBoolean("online", now != null);
            if (now != null && before != null) core.putFloat("usage", usage(before, now));
            if (now != null) core.putInt("frequency_mhz", (int) (readLong(node + "scaling_cur_freq") / 1000));
            core.putInt("max_mhz", (int) (readLong(node + "cpuinfo_max_freq") / 1000));
            String governor = read(node + "scaling_governor");
            core.putString("governor", governor == null ? "" : governor.trim());
            cores.add(core);
        }
        b.putParcelableArrayList("cores", cores);
        if (processes) collectProcesses(b, totalDelta, count);
        else processTicks = new ArrayMap<>();
        cpuTicks = current;
    }

    private void collectProcesses(Bundle b, long totalDelta, int cores) {
        ArrayMap<Integer, OptimizationCpuSampler.Sample> current = new ArrayMap<>();
        ArrayList<Bundle> rows = new ArrayList<>();
        for (ActivityManager.RunningAppProcessInfo process : runningProcesses(context)) {
            String stat = readQuietly("/proc/" + process.pid + "/stat");
            if (stat == null) continue;
            OptimizationCpuSampler.Sample sample;
            try { sample = OptimizationCpuSampler.parseProcessStat(stat); }
            catch (IllegalArgumentException e) { continue; }
            current.put(process.pid, sample);
            float cpu = OptimizationCpuSampler.percent(
                    processTicks.get(process.pid), sample, totalDelta, cores);
            if (cpu < 0.1f) continue;
            Bundle row = new Bundle();
            row.putInt("pid", process.pid);
            row.putString("name", process.processName);
            row.putFloat("cpu", cpu);
            rows.add(row);
        }
        processTicks = current;
        rows.sort((left, right) -> Float.compare(right.getFloat("cpu"), left.getFloat("cpu")));
        b.putInt("process_count", current.size());
        b.putParcelableArrayList("processes", limit(rows, MAX_TOP_PROCESSES));
    }

    private void collectMemory(Bundle b) {
        String info = read("/proc/meminfo");
        if (info != null) for (String line : info.split("\n")) {
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String key = switch (line.substring(0, colon)) {
                case "MemTotal" -> "memory_total_kb";
                case "MemAvailable" -> "memory_available_kb";
                case "MemFree" -> "memory_free_kb";
                case "Cached" -> "memory_cached_kb";
                case "AnonPages" -> "memory_apps_kb";
                case "Slab" -> "memory_kernel_kb";
                case "SwapTotal" -> "swap_total_kb";
                case "SwapFree" -> "swap_free_kb";
                default -> null;
            };
            if (key != null) b.putLong(key, leadingLong(line.substring(colon + 1)));
        }
        String zram = read("/sys/block/zram0/mm_stat");
        if (zram == null) return;
        String[] parts = zram.trim().split("\\s+");
        if (parts.length < 3) return;
        b.putLong("zram_original_kb", parseLong(parts[0]) / 1024);
        b.putLong("zram_used_kb", parseLong(parts[2]) / 1024);
    }

    private void collectThermal(Bundle b, long now, boolean includeCooling) {
        if (thermalZones == null) resolveThermal();
        if (thermal == null || now - thermalAt >= THERMAL_INTERVAL_MS
                || includeCooling && !thermal.containsKey("cooling")) {
            thermal = new Bundle();
            thermalAt = now;
            ArrayList<Bundle> zones = new ArrayList<>();
            for (String[] zone : thermalZones) {
                long raw = readLong(zone[1]);
                float celsius = Math.abs(raw) > 200 ? raw / 1000f : raw;
                if (raw == 0 || celsius < -30f || celsius > 150f) continue;
                Bundle row = new Bundle();
                row.putString("name", zone[0]);
                row.putFloat("celsius", celsius);
                zones.add(row);
            }
            zones.sort((left, right) -> Float.compare(right.getFloat("celsius"), left.getFloat("celsius")));
            thermal.putParcelableArrayList("zones", limit(zones, MAX_THERMAL_ZONES));
            if (includeCooling) thermal.putParcelableArrayList("cooling", readCooling());
        }
        b.putAll(thermal);
        PowerManager power = context.getSystemService(PowerManager.class);
        b.putInt("thermal_status", power == null ? -1 : power.getCurrentThermalStatus());
    }

    private ArrayList<Bundle> readCooling() {
        ArrayList<Bundle> rows = new ArrayList<>();
        for (String[] device : coolingDevices) {
            long state = readLong(device[1]);
            if (state <= 0) continue;
            Bundle row = new Bundle();
            row.putString("name", device[0]);
            row.putInt("state", (int) state);
            row.putInt("max", (int) readLong(device[2]));
            rows.add(row);
        }
        return limit(rows, MAX_THERMAL_ZONES);
    }

    private void resolveThermal() {
        thermalZones = new ArrayList<>();
        coolingDevices = new ArrayList<>();
        File[] nodes = new File("/sys/class/thermal").listFiles();
        if (nodes == null) return;
        Arrays.sort(nodes);
        for (File node : nodes) {
            boolean zone = node.getName().startsWith("thermal_zone");
            if (!zone && !node.getName().startsWith("cooling_device")) continue;
            String type = read(node + "/type");
            if (type == null || type.isBlank()) continue;
            type = type.trim();
            if (!zone) {
                coolingDevices.add(new String[] {type, node + "/cur_state", node + "/max_state"});
                continue;
            }
            if (NON_THERMAL_ZONE.matcher(type.toLowerCase(Locale.ROOT)).find()) continue;
            String mode = read(node + "/mode");
            if (mode != null && "disabled".equals(mode.trim())) continue;
            thermalZones.add(new String[] {type, node + "/temp"});
        }
    }

    private void collectGpu(Bundle b) {
        if (gpu == null) gpu = resolveGpu();
        int current = megahertz(firstLong(gpu.current));
        int maximum = megahertz(firstLong(gpu.maximum));
        if (current <= 0 && maximum <= 0) return;
        b.putInt("gpu_mhz", current);
        b.putInt("gpu_max_mhz", maximum);
        for (String path : gpu.busy) {
            String value = read(path);
            if (value == null) continue;
            b.putFloat("gpu_busy", Math.max(0f, Math.min(100f, leadingLong(value))));
            break;
        }
        String governor = read(gpu.governor);
        b.putString("gpu_governor", governor == null ? "" : governor.trim());
    }

    private static Gpu resolveGpu() {
        Gpu result = new Gpu();
        String kgsl = "/sys/class/kgsl/kgsl-3d0/";
        if (new File(kgsl).isDirectory()) {
            result.current = new String[] {kgsl + "gpuclk", kgsl + "devfreq/cur_freq"};
            result.maximum = new String[] {kgsl + "max_gpuclk", kgsl + "devfreq/max_freq"};
            result.busy = new String[] {kgsl + "gpu_busy_percentage"};
            result.governor = kgsl + "devfreq/governor";
            return result;
        }
        File[] nodes = new File("/sys/class/devfreq").listFiles();
        if (nodes != null) for (File node : nodes) {
            String name = node.getName().toLowerCase(Locale.ROOT);
            if (!name.contains("gpu") && !name.contains("mali") && !name.contains("kgsl")) continue;
            result.current = new String[] {node + "/cur_freq"};
            result.maximum = new String[] {node + "/max_freq"};
            result.busy = new String[] {node + "/utilization", "/sys/kernel/gpu/gpu_busy"};
            result.governor = node + "/governor";
            break;
        }
        return result;
    }

    private void collectStorage(Bundle b, long elapsed) {
        try {
            StatFs data = new StatFs("/data");
            b.putLong("data_total", data.getTotalBytes());
            b.putLong("data_available", data.getAvailableBytes());
        } catch (IllegalArgumentException ignored) { }
        String stats = read("/proc/diskstats");
        if (stats != null) {
            long[] sectors = parseDiskSectors(stats);
            if (elapsed > 0 && diskSectors != null) {
                b.putLong("read_rate", Math.max(0, sectors[0] - diskSectors[0]) * 512 * 1000 / elapsed);
                b.putLong("write_rate", Math.max(0, sectors[1] - diskSectors[1]) * 512 * 1000 / elapsed);
            }
            diskSectors = sectors;
        }
        if (storageHealth == null) storageHealth = readStorageHealth();
        b.putAll(storageHealth);
    }

    private Bundle readStorageHealth() {
        Bundle result = new Bundle();
        List<String> candidates = new ArrayList<>();
        for (String root : new String[] {"/sys/devices/platform/soc", "/sys/devices/soc",
                "/sys/devices/platform"}) {
            String[] names = new File(root).list();
            if (names == null) continue;
            Arrays.sort(names);
            for (String name : names) {
                if (name.endsWith(".ufshc") || name.endsWith(".ufs")) candidates.add(root + "/" + name);
            }
        }
        candidates.add("/sys/devices/platform/bootdevice");
        candidates.add("/sys/block/sda/device");
        for (String candidate : candidates) {
            String node = candidate + "/health_descriptor/";
            int life = Math.max(hex(read(node + "life_time_estimation_a")),
                    hex(read(node + "life_time_estimation_b")));
            if (life < 0) continue;
            result.putInt("storage_life", life);
            result.putInt("storage_eol", hex(read(node + "eol_info")));
            return result;
        }
        String emmc = read("/sys/block/mmcblk0/device/life_time");
        if (emmc == null) return result;
        int life = -1;
        for (String value : emmc.trim().split("\\s+")) life = Math.max(life, hex(value));
        if (life < 0) return result;
        result.putInt("storage_life", life);
        result.putInt("storage_eol", hex(read("/sys/block/mmcblk0/device/pre_eol_info")));
        return result;
    }

    private void collectThreads(Bundle b, boolean comparable) {
        long total = totalTicks();
        long totalDelta = comparable && total > 0 && serverTotalTicks > 0 ? total - serverTotalTicks : 0;
        int cores = Runtime.getRuntime().availableProcessors();
        ArrayMap<Integer, OptimizationCpuSampler.Sample> current = new ArrayMap<>();
        Map<String, Bundle> groups = new ArrayMap<>();
        ArrayList<Bundle> threads = new ArrayList<>();
        float cpuTotal = 0f;
        String[] ids = new File("/proc/self/task").list();
        if (ids != null) for (String id : ids) {
            String stat = readQuietly("/proc/self/task/" + id + "/stat");
            if (stat == null) continue;
            int tid = (int) parseLong(id);
            OptimizationCpuSampler.Sample sample;
            try { sample = OptimizationCpuSampler.parseProcessStat(stat); }
            catch (IllegalArgumentException e) { continue; }
            current.put(tid, sample);
            float cpu = OptimizationCpuSampler.percent(threadTicks.get(tid), sample, totalDelta, cores);
            cpuTotal += cpu;
            String name = stat.substring(stat.indexOf('(') + 1, stat.lastIndexOf(')'));
            String key = threadGroup(name);
            Bundle group = groups.get(key);
            if (group == null) {
                group = new Bundle();
                group.putString("key", key);
                groups.put(key, group);
            }
            group.putInt("count", group.getInt("count") + 1);
            group.putFloat("cpu", group.getFloat("cpu") + cpu);
            Bundle row = new Bundle();
            row.putInt("id", tid);
            row.putString("name", name);
            row.putFloat("cpu", cpu);
            threads.add(row);
        }
        threadTicks = current;
        serverTotalTicks = total;
        ArrayList<Bundle> groupRows = new ArrayList<>(groups.values());
        groupRows.sort((left, right) -> {
            int cpu = Float.compare(right.getFloat("cpu"), left.getFloat("cpu"));
            return cpu != 0 ? cpu : Integer.compare(right.getInt("count"), left.getInt("count"));
        });
        threads.removeIf(row -> row.getFloat("cpu") <= 0f);
        threads.sort((left, right) -> Float.compare(right.getFloat("cpu"), left.getFloat("cpu")));
        b.putBoolean("sampled", totalDelta > 0);
        b.putFloat("cpu", cpuTotal);
        b.putInt("thread_count", current.size());
        b.putParcelableArrayList("groups", groupRows);
        b.putParcelableArrayList("threads", limit(threads, MAX_THREADS));
    }

    static List<ActivityManager.RunningAppProcessInfo> runningProcesses(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> processes =
                manager == null ? null : manager.getRunningAppProcesses();
        return processes == null ? new ArrayList<>() : processes;
    }

    static long totalTicks() {
        String stat = readQuietly("/proc/stat");
        if (stat == null) return 0;
        int end = stat.indexOf('\n');
        try { return OptimizationCpuSampler.parseTotalTicks(end < 0 ? stat : stat.substring(0, end)); }
        catch (IllegalArgumentException e) { return 0; }
    }

    static String threadGroup(String thread) {
        String name = thread.toLowerCase(Locale.ROOT);
        if (name.startsWith("binder:") || name.startsWith("hwbinder:")) return "binder";
        if (name.equals("system_server")) return "main";
        if (containsAny(name, "heaptask", "finalizer", "referencequeue", "jit thread", "signal catcher",
                "profile saver", "runtime worker")) return "runtime";
        if (containsAny(name, "input")) return "input";
        if (containsAny(name, "android.display", "android.anim", "windowmanager", "renderthread",
                "snapshot", "surface", "wmshell")) return "window";
        if (containsAny(name, "activitymanager", "activitytask", "cachedapp", "oomadj", "broadcast",
                "processstats")) return "activity";
        if (containsAny(name, "package")) return "package";
        if (containsAny(name, "power", "battery", "thermal", "alarm")) return "power";
        if (containsAny(name, "connectivity", "network", "wifi", "ethernet", "tether", "netd")) return "network";
        if (containsAny(name, "audio", "camera", "media", "vibrator")) return "media";
        if (containsAny(name, "sensor", "location", "gnss")) return "location";
        if (containsAny(name, "jobs", "syncmanager")) return "jobs";
        if (containsAny(name, "storage", "backup")) return "storage";
        if (name.startsWith("pool-") || containsAny(name, "asynctask", "dispatcher")) return "pool";
        if (name.startsWith("android.")) return "handler";
        return "other";
    }

    private static boolean containsAny(String value, String... parts) {
        for (String part : parts) if (value.contains(part)) return true;
        return false;
    }

    static long[] parseTicks(String line) {
        String[] fields = line.trim().split("\\s+");
        long[] ticks = new long[8];
        for (int i = 0; i < ticks.length && i + 1 < fields.length; i++) ticks[i] = parseLong(fields[i + 1]);
        return ticks;
    }

    static float usage(long[] before, long[] now) {
        long total = sum(now) - sum(before);
        long idle = now[3] + now[4] - before[3] - before[4];
        return total <= 0 ? 0f : Math.max(0f, Math.min(100f, (total - idle) * 100f / total));
    }

    static long[] parseDiskSectors(String stats) {
        long[] sectors = new long[2];
        for (String line : stats.split("\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 10 || !DISK.matcher(fields[2]).matches()) continue;
            sectors[0] += parseLong(fields[5]);
            sectors[1] += parseLong(fields[9]);
        }
        return sectors;
    }

    static float[] parsePressure(String value) {
        float[] result = new float[6];
        for (String line : value.split("\n")) {
            int offset = line.startsWith("some ") ? 0 : line.startsWith("full ") ? 3 : -1;
            if (offset < 0) continue;
            for (String field : line.split("\\s+")) {
                if (field.startsWith("avg10=")) result[offset] = parseFloat(field.substring(6));
                else if (field.startsWith("avg60=")) result[offset + 1] = parseFloat(field.substring(6));
                else if (field.startsWith("avg300=")) result[offset + 2] = parseFloat(field.substring(7));
            }
        }
        return result;
    }

    static long statusKb(String status, String key) {
        if (status == null) return 0;
        for (String line : status.split("\n")) {
            if (line.startsWith(key)) return leadingLong(line.substring(key.length()));
        }
        return 0;
    }

    static String readQuietly(String path) {
        try { return Files.readString(new File(path).toPath(), StandardCharsets.ISO_8859_1); }
        catch (IOException | SecurityException e) { return null; }
    }

    private String read(String path) {
        if (path == null || denied.contains(path)) return null;
        try { return Files.readString(new File(path).toPath(), StandardCharsets.ISO_8859_1); }
        catch (AccessDeniedException e) { denied.add(path); return null; }
        catch (IOException | SecurityException e) { return null; }
    }

    private void putPressure(Bundle b, String key, String path) {
        String value = read(path);
        if (value != null) b.putFloatArray(key, parsePressure(value));
    }

    private long readLong(String path) {
        String value = read(path);
        return value == null ? 0 : leadingLong(value);
    }

    private long firstLong(String[] paths) {
        for (String path : paths) {
            long value = readLong(path);
            if (value > 0) return value;
        }
        return 0;
    }

    private static int coreCount(Map<String, long[]> ticks) {
        int count = 0;
        for (String key : ticks.keySet()) {
            if (key.length() > 3) count = Math.max(count, (int) parseLong(key.substring(3)) + 1);
        }
        return count;
    }

    private static float share(long[] before, long[] now, long total, int... fields) {
        long delta = 0;
        for (int field : fields) delta += now[field] - before[field];
        return Math.max(0f, Math.min(100f, delta * 100f / total));
    }

    private static long sum(long[] values) {
        long total = 0;
        for (long value : values) total += value;
        return total;
    }

    static int megahertz(long raw) {
        if (raw >= 10_000_000L) return (int) (raw / 1_000_000L);
        if (raw >= 10_000L) return (int) (raw / 1_000L);
        return (int) raw;
    }

    static int hex(String value) {
        if (value == null) return -1;
        String digits = value.trim().toLowerCase(Locale.ROOT);
        if (digits.startsWith("0x")) digits = digits.substring(2);
        try { return Integer.parseInt(digits, 16); } catch (NumberFormatException e) { return -1; }
    }

    private static long leadingLong(String value) {
        String trimmed = value.trim();
        int end = 0;
        if (trimmed.startsWith("-")) end++;
        while (end < trimmed.length() && Character.isDigit(trimmed.charAt(end))) end++;
        return parseLong(trimmed.substring(0, end));
    }

    private static long parseLong(String value) {
        try { return Long.parseLong(value.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static float parseFloat(String value) {
        try { return Float.parseFloat(value); } catch (NumberFormatException e) { return 0f; }
    }

    private static ArrayList<Bundle> limit(ArrayList<Bundle> rows, int max) {
        return rows.size() <= max ? rows : new ArrayList<>(rows.subList(0, max));
    }
}
