/*
 * Copyright (C) 2025-2026 AxionOS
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

package android.security.gameprops;

import android.app.ActivityManager;
import android.app.IActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.os.Build;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Unified device-props spoofing service.
 *
 * Handles two independent sources:
 *
 *   1. JSON game-props config (stored in Settings.Secure via system_server) — the original
 *      GamePropsSpoofService behaviour, keyed by package name with arbitrary Build field maps.
 *
 *   2. Per-app spoof map (stored in Settings.Secure.PER_APPS_DEVICE_SPOOF) — formerly
 *      PerAppsPropsUtils, maps a package name to a named device profile (e.g. "ROG8P").
 *      Requires a Context to read Settings.Secure at spoof time.
 *
 * Source (1) takes priority: if a package has a JSON game-props entry that entry is applied
 * and per-app lookup is skipped for that package.
 *
 * @hide
 */
public final class GamePropsSpoofService {

    private static final String TAG = "GameProps";

    private static final long LOAD_RETRY_INTERVAL_MS = 1000;

    private static final Object sUnsafeLock = new Object();
    private static boolean sUnsafeLookedUp;
    private static Object sUnsafe;
    private static Method sPutObject;
    private static Method sPutInt;
    private static Method sPutLong;
    private static Method sPutBoolean;
    private static Field sFieldOffset;
    private static Method sFieldGetOffset;

    // -------------------------------------------------------------------------
    // Settings keys (mirrors Settings.Secure constants used by the UI)
    // -------------------------------------------------------------------------

    /** Comma-separated "pkg:profileId" pairs for the active per-app spoof map. */
    private static final String SETTING_PER_APPS        = "per_apps_device_spoof";
    /** Master enable flag for per-app spoofing (int, default 1). */
    private static final String SETTING_PER_APPS_ENABLED = "per_apps_device_spoof_enabled";
    /** JSON array of custom user-defined profiles. */
    private static final String SETTING_CUSTOM_PROFILES = "custom_spoof_profiles";

    // -------------------------------------------------------------------------
    // Singleton
    // -------------------------------------------------------------------------

    private static GamePropsSpoofService sInstance;

    private GamePropsSpoofService() {}

    /** @hide */
    public static synchronized GamePropsSpoofService getInstance() {
        if (sInstance == null) {
            sInstance = new GamePropsSpoofService();
        }
        return sInstance;
    }

    // -------------------------------------------------------------------------
    // JSON game-props state (source 1)
    // -------------------------------------------------------------------------

    private volatile boolean mEnabled      = false;
    private volatile boolean mDebug        = false;
    private volatile boolean mConfigLoaded = false;

    /** packageName → { fieldName → value } from JSON game-props config */
    private volatile Map<String, Map<String, String>> mGameConfigs = Collections.emptyMap();

    private final Object mLoadLock = new Object();
    private long mLastLoadAttempt = 0;
    private boolean mLoadFailureLogged = false;

    // -------------------------------------------------------------------------
    // Built-in device profiles (formerly in PerAppsPropsUtils static block)
    // -------------------------------------------------------------------------

    /**
     * Built-in named profiles.  Keys match the profile IDs used by
     * UserSelectedAppSpoofSettings / PerAppsPropsUtils.
     *
     * @hide
     */
    public static final Map<String, Map<String, Object>> BUILTIN_PROFILES;

    static {
        BUILTIN_PROFILES = new HashMap<>();
        BUILTIN_PROFILES.put("BS4C",    profile("Black Shark", "2SM-X706B",   "Xiaomi",  "2SM-X706B",   "BlackShark/PRS-H0/Black Shark 4:13/TQ3A.230805.001/20230315:user/release-keys",                                    "2SM-X706B"));
        BUILTIN_PROFILES.put("F5",      profile("Xiaomi",      "23049PCD8G",  "Xiaomi",  "marble",      "Xiaomi/marble_global/marble:14/UKQ1.230917.001/V816.0.2.0.UMRMIXM:user/release-keys",                            "marble"));
        BUILTIN_PROFILES.put("GZF5",    profile("samsung",     "SM-F9460",    "samsung", "Galaxy Z Fold 5", "samsung/q2qzh/q2q:15/UP1A.231005.007/F946BXXU1BWK4:user/release-keys",                                       "SM-F9460"));
        BUILTIN_PROFILES.put("HMV2R",   profile("HONOR",       "VER-N49DP",   "HONOR",   "Honor Magic V2 RSR", "HONOR/VER-N49DP/VER:13/ENG.20240918.123456:user/release-keys",                                            "VER-N49DP"));
        BUILTIN_PROFILES.put("LY700",   profile("Lenovo",      "Lenovo TB-9707F", "Lenovo", "Lenovo Y700", null,                                                                                                           null));
        BUILTIN_PROFILES.put("LY70023", profile("Lenovo",      "TB-9707F",    "Lenovo",  "Legion Y700 (2023)", "Lenovo/TB-9707F/Lenovo TB-9707F:13/TQ3A.230805.001/20230901:user/release-keys",                          "TB-9707F"));
        BUILTIN_PROFILES.put("MI11TP",  profile("Xiaomi",      "2107113SG",   "Xiaomi",  "Xiaomi 11T Pro", "Xiaomi/2107113SI/Mi 11T Pro:13/RKQ1.211001.001/20230410:user/release-keys",                                  "2107113SG"));
        BUILTIN_PROFILES.put("MI13",    profile("Xiaomi",      "2211133G",    "Xiaomi",  "Xiaomi 13",   "Xiaomi/fuxi_eea/fuxi:13/TKQ1.221114.001/OS2.0.102.0.VMCEUXM:user/release-keys",                                 "2211133G"));
        BUILTIN_PROFILES.put("MI13P",   profile("Xiaomi",      "2210132G",    "Xiaomi",  "Xiaomi 13 Pro", "Xiaomi/fuxi_eea/fuxi:13/TKQ1.221114.001/OS2.0.102.0.VMCEUXM:user/release-keys",                              "2210132G"));
        BUILTIN_PROFILES.put("MI14P",   profile("Xiaomi",      "23116PN5BC",  "Xiaomi",  "houji",       "Xiaomi/houji/houji:14/UKQ1.230917.001/V816.0.2.0.UNBCNXM:user/release-keys",                                   "houji"));
        BUILTIN_PROFILES.put("OP12",    profile("OnePlus",     "CPH2581",     "OnePlus", "OP594DL1",    "OnePlus/OP594DL1/OP594DL1:14/UKQ1.230917.001/1702951307528:user/release-keys",                                  "OP594DL1"));
        BUILTIN_PROFILES.put("OP13",    profile("OnePlus",     "PJZ110",      "OnePlus", "OnePlus 13",  "OnePlus/PJZ110/OP5D0DL1:15/AP3A.240617.008/V.1bd19a1-1-2:user/release-keys",                                   "PJZ110"));
        BUILTIN_PROFILES.put("OP8P5G",  profile("OnePlus",     "IN2023",      "OnePlus", "OnePlus 8 Pro 5G", "OnePlus/IN2023/OnePlus8Pro:13/RKQ1.211119.001/20230501:user/release-keys",                                 "IN2023"));
        BUILTIN_PROFILES.put("PXL",     profile("google",      "marlin",      "Google",  "Pixel XL",    "google/marlin/marlin:10/QP1A.191005.007.A3/5972272:user/release-keys",                                          "marlin"));
        BUILTIN_PROFILES.put("PXL10PXL",profile("google",      "Pixel 10 Pro XL", "Google", "mustang", "google/mustang/mustang:16/CP1A.260305.018/14887507:user/release-keys",                                           "mustang"));
        BUILTIN_PROFILES.put("RM9P",    profile("nubia",       "NX769J",      "ZTE",     "REDMAGIC 9 Pro", "nubia/NX769J/NX769J:14/UKQ1.230917.001/20240813.173312:user/release-keys",                                  "NX769J"));
        BUILTIN_PROFILES.put("RM10P",   profile("nubia",       "NX789J",      "ZTE",     "RedMagic 10 Pro", "nubia/NX789J-UN/NX789J:15/AQ3A.240812.002/20241212.194919:user/release-keys",                              "NX789J"));
        BUILTIN_PROFILES.put("RM15P5G", profile("realme",      "RMX5101",     "realme",  "Realme 15 Pro 5G", "realme/RMX5101IN/RE60B4L1:15/AP3A.240617.008/V.R4T2.26cec0e-80bb4e-80b757:user/release-keys",            "RMX5101"));
        BUILTIN_PROFILES.put("RMX14",   profile("realme",      "RMX5070",     "realme",  "Realme 14",   null,                                                                                                             null));
        BUILTIN_PROFILES.put("RMP35G",  profile("realme",      "RMX5070",     "realme",  "Realme P3 5G", "realme/RMX5070/RMX5070:15/SKQ1.230119.001/eng.user.20250415.155201:user/release-keys",                        "RMX5070"));
        BUILTIN_PROFILES.put("ROG6DU",  profile("ASUS",        "AI2203",      "ASUS",    "ROG Phone 6D Ultimate", "ASUS/AI2203/ROG Phone 6D:14/UP1A.231005.007/20240315:user/release-keys",                             "AI2203"));
        BUILTIN_PROFILES.put("ROG8P",   profile("asus",        "ASUS_AI2401_D", "asus",  "ASUS_AI2401_D", "asus/ASUS_AI2401_D/ASUS_AI2401:14/UKQ1.230804.001/34.0210.0210.222-0:user/release-keys",                   "ASUS_AI2401_D"));
        BUILTIN_PROFILES.put("ROG9P",   profile("Asus",        "ASUS_AI2501",  "Asus",   "ROG Phone 9 PRO", null,                                                                                                        null));
        BUILTIN_PROFILES.put("S25U",    profile("Samsung",     "SM-S938B",    "samsung", "Samsung S25 Ultra", null,                                                                                                       null));
    }

    /** Convenience builder for a profile map. Null fp/product are skipped. */
    private static Map<String, Object> profile(String brand, String model, String manufacturer,
            String device, String fingerprint, String product) {
        Map<String, Object> m = new HashMap<>();
        m.put("BRAND",        brand);
        m.put("MODEL",        model);
        m.put("MANUFACTURER", manufacturer);
        m.put("DEVICE",       device);
        if (fingerprint != null) m.put("FINGERPRINT", fingerprint);
        if (product     != null) m.put("PRODUCT",     product);
        return m;
    }

    // -------------------------------------------------------------------------
    // JSON config loading (source 1)
    // -------------------------------------------------------------------------

    /** @hide */
    public void loadConfig() {
        synchronized (mLoadLock) {
            mLastLoadAttempt = SystemClock.uptimeMillis();
            loadConfigInternal();
        }
    }

    private void ensureLoaded() {
        if (mConfigLoaded) return;
        synchronized (mLoadLock) {
            if (mConfigLoaded) return;
            final long now = SystemClock.uptimeMillis();
            if (mLastLoadAttempt != 0 && now - mLastLoadAttempt < LOAD_RETRY_INTERVAL_MS) {
                return;
            }
            mLastLoadAttempt = now;
            loadConfigInternal();
        }
    }

    private void loadConfigInternal() {
        IActivityManager am = ActivityManager.getService();
        if (am == null) {
            if (!mLoadFailureLogged) {
                mLoadFailureLogged = true;
                Log.w(TAG, "ActivityManager not ready, gameprops config load deferred");
            }
            return;
        }

        String content;
        try {
            content = am.getSpoofGamePropsConfig();
        } catch (Throwable e) {
            if (!mLoadFailureLogged) {
                mLoadFailureLogged = true;
                Log.w(TAG, "Failed to fetch gameprops config from system_server: " + e);
            }
            return;
        }
        mLoadFailureLogged = false;

        if (content == null || content.trim().isEmpty()) {
            publish(false, false, Collections.emptyMap());
            Log.d(TAG, "No gameprops config in Settings.Secure");
            return;
        }

        try {
            Config config = parseJson(content);
            publish(config.enabled, config.debug, config.games);
            Log.i(TAG, "Game props config loaded, games=" + config.games.size()
                    + ", enabled=" + config.enabled);
            if (config.debug) {
                for (Map.Entry<String, Map<String, String>> e : config.games.entrySet()) {
                    Log.d(TAG, "Loaded config for " + e.getKey() + ": " + e.getValue());
                }
            }
        } catch (Throwable e) {
            publish(false, false, Collections.emptyMap());
            Log.e(TAG, "Failed to parse game props config, spoofing disabled", e);
        }
    }

    private void publish(boolean enabled, boolean debug, Map<String, Map<String, String>> games) {
        mGameConfigs = games;
        mDebug = debug;
        mEnabled = enabled;
        mConfigLoaded = true;
    }

    private static final class Config {
        boolean enabled;
        boolean debug;
        final Map<String, Map<String, String>> games = new HashMap<>();
    }

    private static Config parseJson(String content) throws IOException {
        Config config = new Config();
        try (JsonReader reader = new JsonReader(new StringReader(content))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                switch (key) {
                    case "enabled":
                        config.enabled = readBoolean(reader);
                        break;
                    case "debug":
                        config.debug = readBoolean(reader);
                        break;
                    case "games":
                        parseGames(reader, config.games);
                        break;
                    default:
                        reader.skipValue();
                        break;
                }
            }
            reader.endObject();
        }
        return config;
    }

    private static void parseGames(JsonReader reader, Map<String, Map<String, String>> out)
            throws IOException {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue();
            return;
        }
        reader.beginObject();
        while (reader.hasNext()) {
            String packageName = reader.nextName();
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue();
                continue;
            }
            Map<String, String> gameProps = new HashMap<>();
            reader.beginObject();
            while (reader.hasNext()) {
                String propKey = reader.nextName();
                String propValue = readScalar(reader);
                if (propValue != null && !propValue.isEmpty()) {
                    gameProps.put(propKey, propValue);
                }
            }
            reader.endObject();
            if (!gameProps.isEmpty()) {
                out.put(packageName, Collections.unmodifiableMap(gameProps));
            }
        }
        reader.endObject();
    }

    private static String readScalar(JsonReader reader) throws IOException {
        switch (reader.peek()) {
            case STRING:
            case NUMBER:
                return reader.nextString();
            case BOOLEAN:
                return String.valueOf(reader.nextBoolean());
            case NULL:
                reader.nextNull();
                return null;
            default:
                reader.skipValue();
                return null;
        }
    }

    private static boolean readBoolean(JsonReader reader) throws IOException {
        switch (reader.peek()) {
            case BOOLEAN:
                return reader.nextBoolean();
            case STRING: {
                String s = reader.nextString().trim();
                return "1".equals(s) || "true".equalsIgnoreCase(s);
            }
            case NUMBER:
                try {
                    return Double.parseDouble(reader.nextString()) != 0;
                } catch (NumberFormatException e) {
                    return false;
                }
            case NULL:
                reader.nextNull();
                return false;
            default:
                reader.skipValue();
                return false;
        }
    }

    // -------------------------------------------------------------------------
    // Public spoof entry points
    // -------------------------------------------------------------------------

    /**
     * Apply spoofing for the given package.
     *
     * Checks JSON game-props first (source 1). If no entry is found there,
     * falls back to the per-app Settings.Secure map (source 2) when a Context
     * is supplied.
     *
     * @hide
     */
    public void spoofForPackage(String packageName, Context context) {
        if (packageName == null) return;
        ensureLoaded();

        // Source 1 — JSON game-props config
        if (mEnabled && mConfigLoaded) {
            Map<String, String> gameProps = mGameConfigs.get(packageName);
            if (gameProps != null && !gameProps.isEmpty()) {
                int ok = 0;
                for (Map.Entry<String, String> entry : gameProps.entrySet()) {
                    if (spoofField(entry.getKey(), entry.getValue(), packageName)) ok++;
                }
                if (ok == gameProps.size()) {
                    Log.i(TAG, "Spoofed " + ok + " props for " + packageName);
                } else {
                    Log.w(TAG, "Spoofed " + ok + "/" + gameProps.size()
                            + " props for " + packageName);
                }
                return; // source 1 wins; skip per-app lookup
            }
        }

        // Source 2 — per-app Settings.Secure map (formerly PerAppsPropsUtils)
        if (context != null) {
            applyPerAppSpoof(packageName, context);
        }
    }

    /**
     * Convenience overload for callers that only have the JSON game-props path
     * (no Context available).
     *
     * @hide
     */
    public void spoofForPackage(String packageName) {
        spoofForPackage(packageName, null);
    }

    // -------------------------------------------------------------------------
    // Per-app spoof logic (source 2 — formerly PerAppsPropsUtils.setProps)
    // -------------------------------------------------------------------------

    private void applyPerAppSpoof(String packageName, Context context) {
        // Check master enable flag
        try {
            int enabled = Settings.Secure.getInt(
                    context.getContentResolver(), SETTING_PER_APPS_ENABLED, 1);
            if (enabled == 0) return;
        } catch (Exception e) {
            if (mDebug) Log.d(TAG, "Could not read per-apps enabled flag: " + e.getMessage());
            return;
        }

        // Read active map: "pkg1:profileId1,pkg2:profileId2,..."
        String spoofedApps;
        try {
            spoofedApps = Settings.Secure.getString(
                    context.getContentResolver(), SETTING_PER_APPS);
        } catch (Exception e) {
            if (mDebug) Log.d(TAG, "Failed to read per-apps setting: " + e.getMessage());
            return;
        }

        if (TextUtils.isEmpty(spoofedApps)) return;

        // Find this package's assigned profile ID
        String profileId = null;
        for (String entry : spoofedApps.split(",")) {
            String[] parts = entry.split(":");
            if (parts.length == 2 && packageName.equals(parts[0])) {
                profileId = parts[1];
                break;
            }
        }
        if (profileId == null) return;

        // Build combined profile map: built-ins + custom user profiles
        Map<String, Map<String, Object>> allProfiles = new HashMap<>(BUILTIN_PROFILES);
        loadCustomProfiles(context, allProfiles);

        Map<String, Object> props = allProfiles.get(profileId);
        if (props == null) {
            if (mDebug) Log.d(TAG, "Unknown profile id '" + profileId
                    + "' for package " + packageName);
            return;
        }

        if (mDebug) Log.d(TAG, "Per-app spoof: " + packageName + " → " + profileId);
        for (Map.Entry<String, Object> prop : props.entrySet()) {
            Object v = prop.getValue();
            if (v != null) spoofField(prop.getKey(), v.toString(), packageName);
        }
    }

    /**
     * Reads custom profiles from Settings.Secure and merges them into {@code out}.
     * Any profile whose id collides with a built-in is skipped (built-ins win).
     */
    private void loadCustomProfiles(Context context, Map<String, Map<String, Object>> out) {
        String json;
        try {
            json = Settings.Secure.getString(
                    context.getContentResolver(), SETTING_CUSTOM_PROFILES);
        } catch (Exception e) {
            return;
        }
        if (TextUtils.isEmpty(json)) return;

        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                String id = obj.getString("id");
                if (out.containsKey(id)) continue; // built-in takes priority

                Map<String, Object> props = new HashMap<>();
                props.put("BRAND",        obj.optString("brand",        ""));
                props.put("MANUFACTURER", obj.optString("manufacturer", ""));
                props.put("DEVICE",       obj.optString("device",       ""));
                props.put("MODEL",        obj.optString("model",        ""));
                String fp   = obj.optString("fingerprint", "");
                String prod = obj.optString("product",     "");
                if (!TextUtils.isEmpty(fp))   props.put("FINGERPRINT", fp);
                if (!TextUtils.isEmpty(prod)) props.put("PRODUCT",     prod);
                out.put(id, props);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse custom spoof profiles", e);
        }
    }

    // -------------------------------------------------------------------------
    // Reflection helpers
    // -------------------------------------------------------------------------

    private boolean spoofField(String fieldName, String value, String packageName) {
        if (value == null || value.isEmpty()) {
            if (mDebug) Log.d(TAG, fieldName + " is empty, skipping");
            return false;
        }

        Field field = findBuildField(fieldName);
        if (field == null) {
            Log.w(TAG, "[" + packageName + "] Unknown Build field: " + fieldName);
            return false;
        }
        if (!Modifier.isStatic(field.getModifiers())) {
            Log.w(TAG, "[" + packageName + "] Not a static field: " + fieldName);
            return false;
        }

        try {
            Object newValue = convert(field.getType(), value);
            if (newValue == null) {
                Log.w(TAG, "[" + packageName + "] Unsupported type " + field.getType()
                        + " for " + fieldName);
                return false;
            }

            field.setAccessible(true);
            Object oldValue;
            try {
                oldValue = field.get(null);
            } finally {
                field.setAccessible(false);
            }

            if (Objects.equals(oldValue, newValue)) {
                if (mDebug) Log.d(TAG, "[" + fieldName + "]: " + value + " (unchanged)");
                return true;
            }

            setStaticField(field, newValue);

            if (mDebug) {
                Log.d(TAG, "[" + packageName + "][" + fieldName + "]: "
                        + oldValue + " -> " + newValue);
            }
            return true;
        } catch (Throwable e) {
            Log.e(TAG, "Failed to spoof " + fieldName + " for " + packageName + ": " + e);
            return false;
        }
    }

    private static Field findBuildField(String fieldName) {
        Field field = getDeclaredField(Build.class, fieldName);
        return field != null ? field : getDeclaredField(Build.VERSION.class, fieldName);
    }

    private static Field getDeclaredField(Class<?> clazz, String name) {
        try {
            return clazz.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private static Object convert(Class<?> type, String value) {
        if (type == String.class) return value;
        String v = value.trim();
        if (type == int.class) return Integer.parseInt(v);
        if (type == long.class) return Long.parseLong(v);
        if (type == boolean.class) {
            if ("true".equalsIgnoreCase(v)) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(v)) return Boolean.FALSE;
            throw new IllegalArgumentException("Not a boolean: " + value);
        }
        return null;
    }

    private static boolean initUnsafe() {
        synchronized (sUnsafeLock) {
            if (sUnsafeLookedUp) {
                return sUnsafe != null && sPutObject != null
                        && (sFieldOffset != null || sFieldGetOffset != null);
            }
            sUnsafeLookedUp = true;

            try {
                Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
                Object unsafe = null;
                for (String name : new String[] { "theUnsafe", "THE_ONE" }) {
                    try {
                        Field f = unsafeClass.getDeclaredField(name);
                        f.setAccessible(true);
                        unsafe = f.get(null);
                        if (unsafe != null) break;
                    } catch (Throwable ignored) {
                    }
                }
                if (unsafe == null) {
                    try {
                        unsafe = unsafeClass.getMethod("getUnsafe").invoke(null);
                    } catch (Throwable ignored) {
                    }
                }
                if (unsafe == null) {
                    Log.w(TAG, "sun.misc.Unsafe instance unavailable");
                    return false;
                }

                sPutObject = unsafeClass.getMethod("putObject",
                        Object.class, long.class, Object.class);
                sPutInt = unsafeClass.getMethod("putInt", Object.class, long.class, int.class);
                sPutLong = unsafeClass.getMethod("putLong", Object.class, long.class, long.class);
                try {
                    sPutBoolean = unsafeClass.getMethod("putBoolean",
                            Object.class, long.class, boolean.class);
                } catch (NoSuchMethodException ignored) {
                }
                sUnsafe = unsafe;
            } catch (Throwable t) {
                Log.w(TAG, "Failed to resolve sun.misc.Unsafe: " + t);
                sUnsafe = null;
                return false;
            }

            try {
                Field f = Field.class.getDeclaredField("offset");
                f.setAccessible(true);
                sFieldOffset = f;
            } catch (Throwable ignored) {
            }
            if (sFieldOffset == null) {
                try {
                    Method m = Field.class.getDeclaredMethod("getOffset");
                    m.setAccessible(true);
                    sFieldGetOffset = m;
                } catch (Throwable ignored) {
                }
            }
            if (sFieldOffset == null && sFieldGetOffset == null) {
                Log.w(TAG, "Unable to resolve java.lang.reflect.Field offset");
                return false;
            }
            return true;
        }
    }

    private static long fieldOffset(Field field) throws ReflectiveOperationException {
        if (sFieldOffset != null) {
            return ((Number) sFieldOffset.get(field)).longValue();
        }
        return ((Number) sFieldGetOffset.invoke(field)).longValue();
    }

    private static void putStaticViaUnsafe(Field field, Object value)
            throws ReflectiveOperationException {
        if (!initUnsafe()) {
            throw new IllegalStateException("Unsafe fallback unavailable");
        }
        if (!Modifier.isStatic(field.getModifiers())) {
            throw new IllegalArgumentException(field.getName() + " is not static");
        }

        Object base = field.getDeclaringClass();
        long offset = fieldOffset(field);
        Class<?> type = field.getType();

        if (!type.isPrimitive()) {
            sPutObject.invoke(sUnsafe, base, offset, value);
        } else if (type == int.class) {
            sPutInt.invoke(sUnsafe, base, offset, ((Number) value).intValue());
        } else if (type == long.class) {
            sPutLong.invoke(sUnsafe, base, offset, ((Number) value).longValue());
        } else if (type == boolean.class && sPutBoolean != null) {
            sPutBoolean.invoke(sUnsafe, base, offset, (Boolean) value);
        } else {
            throw new IllegalArgumentException("Unsupported static type " + type);
        }
    }

    private static void setStaticField(Field field, Object value) throws Exception {
        field.setAccessible(true);
        try {
            try {
                field.set(null, value);
            } catch (IllegalAccessException e) {
                putStaticViaUnsafe(field, value);
            }
            Object now = field.get(null);
            if (!Objects.equals(now, value)) {
                throw new IllegalStateException("write to " + field.getName()
                        + " did not stick (still " + now + ")");
            }
        } finally {
            field.setAccessible(false);
        }
    }

    // -------------------------------------------------------------------------
    // Accessors (unchanged public API)
    // -------------------------------------------------------------------------

    /** @hide */
    public boolean isEnabled() {
        ensureLoaded();
        return mEnabled && mConfigLoaded;
    }

    /** @hide */
    public boolean hasConfigForPackage(String packageName) {
        if (packageName == null) return false;
        ensureLoaded();
        return mGameConfigs.containsKey(packageName);
    }

    /** @hide */
    public Map<String, Map<String, String>> getAllGameConfigs() {
        ensureLoaded();
        return new HashMap<>(mGameConfigs);
    }

    /** @hide */
    public boolean isConfigLoaded() {
        return mConfigLoaded;
    }
}
