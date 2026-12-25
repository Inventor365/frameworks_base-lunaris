/*
 * Copyright (C) 2026 Lunaris AOSP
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

package com.android.internal.util.lunaris;

import android.app.ActivityThread;
import android.os.SystemProperties;

/**
 * Runtime configuration and constants for built-in install bypass options.
 * All checks are restricted to {@code system_server} where the checks run
 * and avoid unnecessary property reads in application processes.
 *
 * @hide
 */
public final class InstallBypassUtils {

    public static final String PROP_BYPASS_MIN_SDK =
            "persist.sys.installbypass.bypass_min_sdk";
    public static final String PROP_BYPASS_VERIFICATION =
            "persist.sys.installbypass.bypass_verification";
    public static final String PROP_BYPASS_RESOURCE_ARSC_RESTRICTIONS =
            "persist.sys.installbypass.bypass_resource_arsc";
    public static final String PROP_BYPASS_DIGEST =
            "persist.sys.installbypass.bypass_digest";
    public static final String PROP_BYPASS_EXACT_SIGNATURE_MATCH =
            "persist.sys.installbypass.bypass_exact_sig_match";
    public static final String PROP_USE_PREVIOUS_SIGNATURES =
            "persist.sys.installbypass.use_previous_signatures";
    public static final String PROP_ALLOW_HIDDEN_APIS_FOR_SYSTEM_APPS =
            "persist.sys.installbypass.allow_hidden_apis_for_system_apps";
    public static final String PROP_BYPASS_SHARED_USER =
            "persist.sys.installbypass.bypass_shared_user";
    public static final String PROP_DISABLE_VERIFICATION_AGENT =
            "persist.sys.installbypass.disable_verification_agent";
    public static final String PROP_DISABLE_DEVELOPER_VERIFICATION =
            "persist.sys.installbypass.disable_developer_verification";

    /**
     * Fallback certificate used when bypassing verification on an unsigned APK
     * and no previous or embedded signature can be extracted.
     */
    public static final String DEFAULT_SIGNATURE =
            "308203c6308202aea003020102021426d148b7c65944abcf3a683b4c3dd3b139c4ec85300d06092a864886f7"
            + "0d01010b05003074310b3009060355040613025553311330110603550408130a43616c69666f726e696131"
            + "1630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e"
            + "632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f6964301e170d31"
            + "39303130323138353233385a170d3439303130323138353233385a3074310b300906035504061302555331"
            + "1330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e20566965"
            + "7731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110"
            + "300e06035504031307416e64726f696430820122300d06092a864886f70d01010105000382010f00308201"
            + "0a028201010087fcde48d9beaeba37b733a397ae586fb42b6c3f4ce758dc3ef1327754a049b58f738664ec"
            + "e587994f1c6362f98c9be5fe82c72177260c390781f74a10a8a6f05a6b5ca0c7c5826e15526d8d7f0e74f2"
            + "170064896b0cf32634a388e1a975ed6bab10744d9b371cba85069834bf098f1de0205cdee8e715759d302a"
            + "64d248067a15b9beea11b61305e367ac71b1a898bf2eec7342109c9c5813a579d8a1b3e6a3fe290ea82e27"
            + "fdba748a663f73cca5807cff1e4ad6f3ccca7c02945926a47279d1159599d4ecf01c9d0b62e385c6320a7a"
            + "1e4ddc9833f237e814b34024b9ad108a5b00786ea15593a50ca7987cbbdc203c096eed5ff4bf8a63d27d33"
            + "ecc963990203010001a350304e300c0603551d13040530030101ff301d0603551d0e04160414a361efb002"
            + "034d596c3a60ad7b0332012a16aee3301f0603551d23041830168014a361efb002034d596c3a60ad7b0332"
            + "012a16aee3300d06092a864886f70d01010b0500038201010022ccb684a7a8706f3ee7c81d6750fd662bf3"
            + "9f84805862040b625ddf378eeefae5a4f1f283deea61a3c7f8e7963fd745415153a531912b82b596e74092"
            + "87ba26fb80cedba18f22ae3d987466e1fdd88e440402b2ea2819db5392cadee501350e81b8791675ea1a2e"
            + "d7ef7696dff273f13fb742bb9625fa12ce9c2cb0b7b3d94b21792f1252b1d9e4f7012cb341b62ff556e686"
            + "4b40927e942065d8f0f51273fcda979b8832dd5562c79acf719de6be5aee2a85f89265b071bf38339e2d31"
            + "041bc501d5e0c034ab1cd9c64353b10ee70b49274093d13f733eb9d3543140814c72f8e003f301c7a00b18"
            + "72cc008ad55e26df2e8f07441002c4bcb7dc746745f0db";

    private InstallBypassUtils() {
    }

    private static boolean isEnabled(String prop) {
        return ActivityThread.isSystem() && SystemProperties.getBoolean(prop, false);
    }

    public static boolean isBypassMinSdkEnabled() {
        return isEnabled(PROP_BYPASS_MIN_SDK);
    }

    public static boolean isBypassVerificationEnabled() {
        return isEnabled(PROP_BYPASS_VERIFICATION);
    }

    public static boolean isBypassResourceArscRestrictionsEnabled() {
        return isEnabled(PROP_BYPASS_RESOURCE_ARSC_RESTRICTIONS);
    }

    public static boolean isBypassDigestEnabled() {
        return isEnabled(PROP_BYPASS_DIGEST);
    }

    public static boolean isBypassExactSignatureMatchEnabled() {
        return isEnabled(PROP_BYPASS_EXACT_SIGNATURE_MATCH);
    }

    public static boolean isUsePreviousSignaturesEnabled() {
        return isEnabled(PROP_USE_PREVIOUS_SIGNATURES);
    }

    public static boolean isAllowHiddenApisForSystemAppsEnabled() {
        return isEnabled(PROP_ALLOW_HIDDEN_APIS_FOR_SYSTEM_APPS);
    }

    public static boolean isBypassSharedUserEnabled() {
        return isEnabled(PROP_BYPASS_SHARED_USER);
    }

    public static boolean isDisableVerificationAgentEnabled() {
        return isEnabled(PROP_DISABLE_VERIFICATION_AGENT);
    }

    public static boolean isDisableDeveloperVerificationEnabled() {
        return isEnabled(PROP_DISABLE_DEVELOPER_VERIFICATION);
    }
}
