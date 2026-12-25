/*
 * SPDX-FileCopyrightText: 2026 ASCP OS
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

import android.annotation.NonNull;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import com.android.internal.R;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Cleans the links found in selected text: it unwraps known redirects, optionally resolves HTTP
 * redirections, applies site-specific rules, and removes tracking and shortener parameters, as
 * chosen in the Link Cleaner settings.
 */
public final class LinkCleaner {
    private static final String TAG = "LinkCleaner";

    private static final String EXTRA_LINKS_CLEANED =
            "com.android.internal.linkcleaner.extra.LINKS_CLEANED";

    public static final int MAX_SCANNED_LENGTH = 10000;
    private static final int THREAD_COUNT = 4;
    private static final long THREAD_KEEP_ALIVE_SECONDS = 30L;

    static final class Modules {
        final boolean redirection;
        final boolean builtinRules;
        final boolean trackers;
        final boolean shorteners;

        Modules(ContentResolver resolver) {
            redirection = isOn(resolver, Settings.Secure.LINK_CLEANER_REDIRECTION, false);
            builtinRules = isOn(resolver, Settings.Secure.LINK_CLEANER_BUILTIN_RULES, true);
            trackers = isOn(resolver, Settings.Secure.LINK_CLEANER_TRACKERS, true);
            shorteners = isOn(resolver, Settings.Secure.LINK_CLEANER_SHORTENERS, true);
        }

        Modules(boolean redirection, boolean builtinRules, boolean trackers, boolean shorteners) {
            this.redirection = redirection;
            this.builtinRules = builtinRules;
            this.trackers = trackers;
            this.shorteners = shorteners;
        }
    }

    private static final class ExecutorHolder {
        static final ExecutorService EXECUTOR = createExecutor();

        private static ExecutorService createExecutor() {
            final ThreadPoolExecutor executor = new ThreadPoolExecutor(
                    THREAD_COUNT,
                    THREAD_COUNT,
                    THREAD_KEEP_ALIVE_SECONDS,
                    TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(),
                    runnable -> {
                        final Thread thread = new Thread(runnable, TAG);
                        thread.setDaemon(true);
                        return thread;
                    });
            executor.allowCoreThreadTimeOut(true);
            return executor;
        }
    }

    /** Returns whether the text contains at least one cleanable link. */
    public static boolean containsLink(CharSequence text) {
        return LinkExtractor.containsCleanableLink(text);
    }

    public static boolean canClean(@NonNull Context context, CharSequence text) {
        return !TextUtils.isEmpty(text)
                && text.length() <= MAX_SCANNED_LENGTH
                && isOn(context.getContentResolver(), Settings.Secure.LINK_CLEANER_ENABLED, true)
                && TextUtils.indexOf(text, ':') >= 0
                && LinkExtractor.containsCleanableLink(text);
    }

    /** Returns whether the clipboard overlay should offer to clean the links of a clip. */
    public static boolean canCleanClip(@NonNull Context context, ClipData clip) {
        if (clip == null || clip.getItemCount() == 0 || isCleanedClip(clip)) {
            return false;
        }
        final ContentResolver resolver = context.getContentResolver();
        if (!isOn(resolver, Settings.Secure.LINK_CLEANER_ENABLED, true)
                || !isOn(resolver, Settings.Secure.LINK_CLEANER_CLIPBOARD_ACTION, true)) {
            return false;
        }
        final CharSequence text = clip.getItemAt(0).getText();
        return isWorthScanning(text) && LinkExtractor.containsCleanableLink(text);
    }

    /** Creates a clip holding cleaned links, which the clipboard overlay won't offer to clean. */
    public static ClipData newCleanedClip(String cleanedText) {
        final ClipData clip = ClipData.newPlainText(null, cleanedText);
        final PersistableBundle extras = new PersistableBundle();
        extras.putBoolean(EXTRA_LINKS_CLEANED, true);
        clip.getDescription().setExtras(extras);
        return clip;
    }

    /**
     * Cleans every link in the text in the background and passes them, one per line, to the
     * callback on the main thread of the context.
     */
    public static void clean(@NonNull Context context, CharSequence text,
            @NonNull Consumer<String> callback) {
        final List<String> links = LinkExtractor.extract(text);
        if (links.isEmpty()) {
            context.getMainExecutor().execute(
                    () -> callback.accept(text != null ? text.toString() : ""));
            return;
        }
        final Modules modules = new Modules(context.getContentResolver());
        if (modules.redirection && hasHttpLink(links)) {
            Toast.makeText(getAppContext(context), R.string.link_cleaner_cleaning,
                    Toast.LENGTH_SHORT).show();
        }
        if (links.size() == 1) {
            final String link = links.get(0);
            CompletableFuture.supplyAsync(() -> cleanLink(link, modules), ExecutorHolder.EXECUTOR)
                    .exceptionally(error -> link)
                    .thenAcceptAsync(callback, context.getMainExecutor());
            return;
        }
        final List<CompletableFuture<String>> futures = new ArrayList<>(links.size());
        for (String link : links) {
            futures.add(CompletableFuture.supplyAsync(() -> cleanLink(link, modules),
                    ExecutorHolder.EXECUTOR).exceptionally(error -> link));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0])).whenCompleteAsync(
                (unused, error) -> {
                    final List<String> cleanedLinks = new ArrayList<>(links.size());
                    for (int i = 0; i < links.size(); i++) {
                        cleanedLinks.add(futures.get(i).getNow(links.get(i)));
                    }
                    callback.accept(TextUtils.join("\n", cleanedLinks));
                }, context.getMainExecutor());
    }

    public static void onCopied(@NonNull Context context, String cleanedText) {
        if (TextUtils.isEmpty(cleanedText) || !isOn(context.getContentResolver(),
                Settings.Secure.LINK_CLEANER_OPEN_IN_BROWSER, false)) {
            return;
        }
        final String targetUrl = findFirstHttpLine(cleanedText);
        if (targetUrl == null) {
            return;
        }
        final Uri uri = Uri.parse(targetUrl);
        final Context appContext = getAppContext(context);
        try {
            appContext.startActivity(new Intent(Intent.ACTION_VIEW, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Toast.makeText(appContext, R.string.link_cleaner_open_failed,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private static String findFirstHttpLine(String text) {
        int start = 0;
        final int length = text.length();
        while (start < length) {
            int end = text.indexOf('\n', start);
            if (end < 0) {
                end = length;
            }
            final String line = text.substring(start, end);
            if (UriUtils.isValidHttpUrl(line)) {
                return line;
            }
            start = end + 1;
        }
        return null;
    }

    static String cleanLink(String url, Modules modules) {
        final String scheme = Uri.parse(url).getScheme();
        if (scheme == null || !UrlSchemes.needsCleaning(scheme)) {
            return url;
        }
        String result = url;
        if (modules.builtinRules) {
            result = applySafely(result, BuiltinRules::extractRedirects);
        }
        if (modules.redirection) {
            result = applySafely(result, RedirectionHandler::process);
            if (modules.builtinRules) {
                result = applySafely(result, BuiltinRules::extractRedirects);
            }
        }
        boolean strictAllowlist = false;
        if (modules.builtinRules) {
            try {
                final BuiltinRules.Result ruleResult = BuiltinRules.apply(result);
                result = ruleResult.url;
                strictAllowlist = ruleResult.strictAllowlist;
            } catch (RuntimeException e) {
                Log.w(TAG, "Built-in rules step failed", e);
            }
        }
        if (!strictAllowlist) {
            if (modules.trackers) {
                result = applySafely(result, TrackerRemover::process);
            }
            if (modules.shorteners) {
                result = applySafely(result, ShortenerRemover::process);
            }
        }
        return result;
    }

    private static boolean hasHttpLink(List<String> links) {
        for (String link : links) {
            if (UriUtils.isValidHttpUrl(link)) {
                return true;
            }
        }
        return false;
    }

    private static String applySafely(String url, UnaryOperator<String> step) {
        try {
            return step.apply(url);
        } catch (RuntimeException e) {
            Log.w(TAG, "Cleaning step failed", e);
            return url;
        }
    }

    private static boolean isCleanedClip(ClipData clip) {
        final PersistableBundle extras = clip.getDescription().getExtras();
        return extras != null && extras.getBoolean(EXTRA_LINKS_CLEANED, false);
    }

    private static boolean isWorthScanning(CharSequence text) {
        return !TextUtils.isEmpty(text) && text.length() <= MAX_SCANNED_LENGTH
                && TextUtils.indexOf(text, ':') >= 0;
    }

    private static Context getAppContext(Context context) {
        final Context appContext = context.getApplicationContext();
        return appContext != null ? appContext : context;
    }

    private static boolean isOn(ContentResolver resolver, String key, boolean defaultValue) {
        try {
            return Settings.Secure.getInt(resolver, key, defaultValue ? 1 : 0) != 0;
        } catch (SecurityException e) {
            return defaultValue;
        }
    }

    private LinkCleaner() {
    }
}
