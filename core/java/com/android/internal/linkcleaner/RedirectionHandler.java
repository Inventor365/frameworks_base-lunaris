/*
 * SPDX-FileCopyrightText: 2026 ASCP OS
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLConnection;
import java.util.HashSet;
import java.util.Set;

/** Follows HTTP redirects to find where a link really leads, with SSRF and scheme guards. */
final class RedirectionHandler {

    private static final int TIMEOUT_MILLIS = 3000;
    private static final int MAX_REDIRECTS = 5;

    static String process(String url) {
        if (!UriUtils.isValidHttpUrl(url)) {
            return url;
        }
        URL current;
        try {
            current = new URL(url);
            if (!isSafePublicHttpUrl(current)) {
                return url;
            }
        } catch (IOException | RuntimeException e) {
            return url;
        }
        final Set<String> visited = new HashSet<>();
        String currentUrl = current.toString();
        int redirectCount = 0;
        while (redirectCount < MAX_REDIRECTS && visited.add(currentUrl)) {
            final URL next;
            try {
                next = resolve(current);
            } catch (IOException | RuntimeException e) {
                return currentUrl;
            }
            if (next == null) {
                return currentUrl;
            }
            final String nextUrl = next.toString();
            if (nextUrl.equals(currentUrl)) {
                return currentUrl;
            }
            current = next;
            currentUrl = nextUrl;
            redirectCount++;
        }
        return currentUrl;
    }

    private static URL resolve(URL parsed) throws IOException {
        String location = probeRedirect(parsed, "HEAD");
        if (location == null) {
            return null;
        }
        if (location.isEmpty()) {
            location = probeRedirect(parsed, "GET");
            if (location == null || location.isEmpty()) {
                return null;
            }
        }
        final URL target = new URL(parsed, location);
        if (!isSafePublicHttpUrl(target)) {
            return null;
        }
        return target;
    }

    /**
     * Probes for a redirect Location header.
     *
     * @return the raw Location header on 3xx redirect, empty string if HEAD was unsupported and
     *         caller should retry with GET, or null if no redirect occurred.
     */
    private static String probeRedirect(URL url, String method) throws IOException {
        final URLConnection urlConnection = url.openConnection();
        if (!(urlConnection instanceof HttpURLConnection)) {
            return null;
        }
        final HttpURLConnection connection = (HttpURLConnection) urlConnection;
        try {
            connection.setRequestMethod(method);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MILLIS);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            connection.connect();
            final int responseCode = connection.getResponseCode();
            if ("HEAD".equals(method) && (responseCode == HttpURLConnection.HTTP_BAD_METHOD
                    || responseCode == HttpURLConnection.HTTP_NOT_IMPLEMENTED)) {
                return "";
            }
            if (!isRedirectCode(responseCode)) {
                return null;
            }
            final String location = connection.getHeaderField("Location");
            return (location != null && !location.isEmpty()) ? location : null;
        } finally {
            connection.disconnect();
        }
    }

    private static boolean isRedirectCode(int code) {
        return code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
    }

    static boolean isSafePublicHttpUrl(URL url) throws IOException {
        final String protocol = url.getProtocol();
        if (!UrlSchemes.isHttp(protocol)) {
            return false;
        }
        final String host = url.getHost();
        if (host == null || host.isEmpty()) {
            return false;
        }
        final InetAddress[] addresses = InetAddress.getAllByName(host);
        if (addresses == null || addresses.length == 0) {
            return false;
        }
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) {
                return false;
            }
        }
        return true;
    }

    static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        final byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            final int b0 = bytes[0] & 0xFF;
            final int b1 = bytes[1] & 0xFF;
            // 0.0.0.0/8 ("this network")
            if (b0 == 0) {
                return false;
            }
            // 100.64.0.0/10 (Carrier-Grade NAT / shared address space)
            if (b0 == 100 && (b1 & 0xC0) == 64) {
                return false;
            }
            // 240.0.0.0/4 (reserved / broadcast)
            if (b0 >= 240) {
                return false;
            }
        } else if (bytes.length == 16) {
            final int b0 = bytes[0] & 0xFF;
            // fc00::/7 (IPv6 Unique Local Address)
            if ((b0 & 0xFE) == 0xFC) {
                return false;
            }
        }
        return true;
    }

    private RedirectionHandler() {
    }
}
