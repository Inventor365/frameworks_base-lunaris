/*
 * SPDX-FileCopyrightText: 2026 ASCP OS
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class UrlSchemes {

    static final int MAX_SCHEME_LENGTH = 11;

    static final class Scheme {
        final String name;
        final boolean needsCleaning;
        final boolean requiresHost;

        Scheme(String name, boolean needsCleaning, boolean requiresHost) {
            this.name = name;
            this.needsCleaning = needsCleaning;
            this.requiresHost = requiresHost;
        }
    }

    private static final Map<String, Scheme> SCHEMES = createSchemes();

    private static Map<String, Scheme> createSchemes() {
        final Scheme[] all = {
                new Scheme("android-app", true, false),
                new Scheme("bitcoin", false, false),
                new Scheme("data", false, false),
                new Scheme("discord", true, false),
                new Scheme("file", false, false),
                new Scheme("ftp", false, true),
                new Scheme("ftps", false, true),
                new Scheme("geo", false, false),
                new Scheme("git", false, false),
                new Scheme("http", true, true),
                new Scheme("https", true, true),
                new Scheme("intent", true, false),
                new Scheme("ios-app", true, false),
                new Scheme("itms", true, false),
                new Scheme("itms-apps", true, false),
                new Scheme("magnet", false, false),
                new Scheme("mailto", false, false),
                new Scheme("maps", true, false),
                new Scheme("market", true, false),
                new Scheme("netflix", true, false),
                new Scheme("sftp", false, true),
                new Scheme("slack", true, false),
                new Scheme("sms", false, false),
                new Scheme("spotify", true, false),
                new Scheme("steam", true, false),
                new Scheme("tel", false, false),
                new Scheme("telegram", false, false),
                new Scheme("twitch", true, false),
                new Scheme("webcal", true, true),
                new Scheme("whatsapp", false, false),
                new Scheme("youtube", true, false),
        };
        final Map<String, Scheme> map = new HashMap<>(all.length * 2);
        for (Scheme scheme : all) {
            map.put(scheme.name, scheme);
        }
        return Map.copyOf(map);
    }

    static Scheme find(String scheme) {
        if (scheme == null || scheme.isEmpty() || scheme.length() > MAX_SCHEME_LENGTH) {
            return null;
        }
        return SCHEMES.get(scheme.toLowerCase(Locale.ROOT));
    }

    static boolean isSupported(String scheme) {
        return find(scheme) != null;
    }

    static boolean needsCleaning(String scheme) {
        final Scheme found = find(scheme);
        return found != null && found.needsCleaning;
    }

    static boolean requiresHost(String scheme) {
        final Scheme found = find(scheme);
        return found != null && found.requiresHost;
    }

    static boolean isHttp(String scheme) {
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    private UrlSchemes() {
    }
}
