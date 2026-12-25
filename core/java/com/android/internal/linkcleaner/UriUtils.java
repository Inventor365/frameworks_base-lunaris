/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

import android.net.Uri;
import android.text.TextUtils;

import java.util.function.Predicate;

/** Lossless URI helpers that preserve percent-encoding, repeated parameters, and fragments. */
final class UriUtils {

    /**
     * Filters query parameters using the encoded query string so that scheme, authority,
     * path, kept parameter values, repeated parameters, and fragment encoding remain intact.
     */
    static String filterQueryParameters(String url, Predicate<String> keepParam) {
        final Uri uri = Uri.parse(url);
        if (!uri.isHierarchical()) {
            return url;
        }
        final String rawQuery = uri.getEncodedQuery();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return url;
        }
        final StringBuilder newQuery = new StringBuilder();
        boolean changed = false;
        int start = 0;
        final int length = rawQuery.length();
        while (start <= length) {
            int amp = rawQuery.indexOf('&', start);
            if (amp == -1) {
                amp = length;
            }
            if (amp > start) {
                final String pair = rawQuery.substring(start, amp);
                final int eq = pair.indexOf('=');
                final String encodedName = eq >= 0 ? pair.substring(0, eq) : pair;
                final String decodedName = Uri.decode(encodedName);
                if (keepParam.test(decodedName)) {
                    if (newQuery.length() > 0) {
                        newQuery.append('&');
                    }
                    newQuery.append(pair);
                } else {
                    changed = true;
                }
            } else {
                changed = true;
            }
            start = amp + 1;
        }
        if (!changed) {
            return url;
        }
        return uri.buildUpon()
                .encodedQuery(newQuery.length() > 0 ? newQuery.toString() : null)
                .build()
                .toString();
    }

    /** Removes the query string while preserving encoded authority, path, and fragment. */
    static String clearQuery(String url) {
        final Uri uri = Uri.parse(url);
        if (!uri.isHierarchical() || uri.getEncodedQuery() == null) {
            return url;
        }
        return uri.buildUpon().encodedQuery(null).build().toString();
    }

    /** Returns whether the given string is an HTTP(S) URI with a non-empty host. */
    static boolean isValidHttpUrl(String url) {
        if (TextUtils.isEmpty(url)) {
            return false;
        }
        final Uri uri = Uri.parse(url);
        return UrlSchemes.isHttp(uri.getScheme()) && !TextUtils.isEmpty(uri.getHost());
    }

    private UriUtils() {
    }
}
