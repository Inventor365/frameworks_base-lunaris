/*
 * SPDX-FileCopyrightText: 2026 ASCP OS
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

/** Removes known tracking parameters from a link. */
final class TrackerRemover {

    static String process(String url) {
        return UriUtils.filterQueryParameters(url,
                name -> !TrackingParameters.PARAMETERS.contains(name));
    }

    private TrackerRemover() {
    }
}
