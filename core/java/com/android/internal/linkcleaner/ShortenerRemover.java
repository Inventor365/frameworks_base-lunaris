/*
 * SPDX-FileCopyrightText: 2026 ASCP OS
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

import java.util.Locale;

final class ShortenerRemover {

    static String process(String url) {
        return UriUtils.filterQueryParameters(url, name -> !isShortenerParameter(name));
    }

    private static boolean isShortenerParameter(String name) {
        return ShortenerPatterns.EXACT_NAMES.contains(name.toLowerCase(Locale.ROOT))
                || ShortenerPatterns.COMBINED_PATTERN.matcher(name).matches();
    }

    private ShortenerRemover() {
    }
}
