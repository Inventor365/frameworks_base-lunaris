/*
 * SPDX-FileCopyrightText: 2026 ASCP OS
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

import android.net.Uri;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;

final class LinkExtractor {

    private static final String STOP_CHARS = "<>\"'[](){}\\|^`";
    private static final String TRAILING_PUNCTUATION = ".,;:!?)]}>\"'";

    static List<String> extract(CharSequence text) {
        final List<String> links = new ArrayList<>();
        if (TextUtils.isEmpty(text)) {
            return links;
        }
        scan(text, false, links);
        return links;
    }

    static boolean containsLink(CharSequence text) {
        return !TextUtils.isEmpty(text) && scan(text, false, null);
    }

    static boolean containsCleanableLink(CharSequence text) {
        return !TextUtils.isEmpty(text) && scan(text, true, null);
    }

    private static boolean scan(CharSequence text, boolean onlyCleanable, List<String> out) {
        final int length = text.length();
        int searchFrom = 0;
        while (searchFrom < length) {
            final int colon = TextUtils.indexOf(text, ':', searchFrom);
            if (colon < 0) {
                break;
            }
            if (colon == 0 || colon + 1 >= length) {
                searchFrom = colon + 1;
                continue;
            }
            int schemeStart = colon;
            final int minStart = Math.max(0, colon - UrlSchemes.MAX_SCHEME_LENGTH);
            while (schemeStart > minStart && isSchemeChar(text.charAt(schemeStart - 1))) {
                schemeStart--;
            }
            if (schemeStart == colon
                    || (schemeStart > 0 && isBoundaryBlocker(text.charAt(schemeStart - 1)))) {
                searchFrom = colon + 1;
                continue;
            }
            final String schemeName = text.subSequence(schemeStart, colon).toString();
            final UrlSchemes.Scheme scheme = UrlSchemes.find(schemeName);
            if (scheme == null || (onlyCleanable && !scheme.needsCleaning)) {
                searchFrom = colon + 1;
                continue;
            }
            int end = colon + 1;
            while (end < length && !isUrlTerminator(text.charAt(end))) {
                end++;
            }
            if (end == colon + 1) {
                searchFrom = colon + 1;
                continue;
            }
            int trimmedEnd = end;
            while (trimmedEnd > colon + 1
                    && TRAILING_PUNCTUATION.indexOf(text.charAt(trimmedEnd - 1)) >= 0) {
                trimmedEnd--;
            }
            if (trimmedEnd > colon + 1) {
                final String candidate = text.subSequence(schemeStart, trimmedEnd).toString();
                if (isValid(candidate, scheme)) {
                    if (out == null) {
                        return true;
                    }
                    out.add(candidate);
                    searchFrom = end;
                    continue;
                }
            }
            searchFrom = colon + 1;
        }
        return false;
    }

    private static boolean isValid(String link, UrlSchemes.Scheme scheme) {
        final Uri uri = Uri.parse(link);
        final String parsedScheme = uri.getScheme();
        if (parsedScheme == null || !scheme.name.equalsIgnoreCase(parsedScheme)) {
            return false;
        }
        final String ssp = uri.getSchemeSpecificPart();
        if (TextUtils.isEmpty(ssp) || "//".equals(ssp)) {
            return false;
        }
        return !scheme.requiresHost || !TextUtils.isEmpty(uri.getHost());
    }

    private static boolean isSchemeChar(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '-';
    }

    private static boolean isBoundaryBlocker(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-';
    }

    private static boolean isUrlTerminator(char c) {
        return Character.isWhitespace(c) || STOP_CHARS.indexOf(c) >= 0;
    }

    private LinkExtractor() {
    }
}
