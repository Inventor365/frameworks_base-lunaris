/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.server.notification;

import static android.app.NotificationChannel.USER_LOCKED_IMPORTANCE;
import static android.service.notification.Adjustment.TYPE_CONTENT_RECOMMENDATION;
import static android.service.notification.Adjustment.TYPE_NEWS;
import static android.service.notification.Adjustment.TYPE_OTHER;
import static android.service.notification.Adjustment.TYPE_PROMOTION;
import static android.service.notification.Adjustment.TYPE_SOCIAL_MEDIA;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.app.Notification;
import android.app.NotificationChannel;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.service.notification.Adjustment;

import com.android.internal.annotations.VisibleForTesting;

import java.util.Locale;
import java.util.regex.Pattern;

final class NotificationClassifier {

    private static final int MAX_TEXT_LENGTH = 200;

    private static final int INELIGIBLE_FLAGS = Notification.FLAG_ONGOING_EVENT
            | Notification.FLAG_NO_CLEAR
            | Notification.FLAG_BUBBLE
            | Notification.FLAG_AUTOGROUP_SUMMARY
            | Notification.FLAG_PROMOTED_ONGOING;

    private static final Pattern CHANNEL_IMPORTANT = words(
            "messages?|messaging|msg|chats?|dms?|direct|conversations?|inbox|calls?|voicemails?"
            + "|security|log ?in|sign ?in|otp|verification|passwords?|accounts?|orders?"
            + "|deliver(?:y|ies)|shipping|shipments?|payments?|transactions?|bank(?:ing)?"
            + "|invoices?|bills?|rides?|trips?|reminders?|alarms?|emergency|downloads?|uploads?");

    private static final Pattern CHANNEL_PROMOTION = words(
            "promos?|promotions?|promotional|marketing|offers|deals|special offer|flash sale"
            + "|discounts?|coupons?|vouchers?|cashback|advertisements?|advertising|ads");

    private static final Pattern CHANNEL_RECOMMENDATION = words(
            "recommendations?|recommended|suggestions?|suggested|for you|discover|newsletters?"
            + "|trending|digest|new (?:videos?|episodes?|releases?|music)");

    private static final Pattern CHANNEL_NEWS = words("news|headlines?");

    private static final Pattern CHANNEL_SOCIAL = words(
            "social|(?:new )?followers?|friend requests?");

    private static final Pattern CHANNEL_SOCIAL_APP = words(
            "likes?|following|comments?|mentions?|reactions?|tags|tagged|stor(?:y|ies)|posts?"
            + "|live videos?");

    private static final Pattern CHANNEL_MEDIA_APP = words("subscriptions?|uploads?");

    private static final Pattern TEXT_SOCIAL = words(
            "(?:liked|reacted to|commented on|replied to|mentioned you in|tagged you in|shared)"
            + " (?:your|a|an|his|her|their) (?:\\w+ )?"
            + "(?:post|photo|video|reel|story|comment|tweet|pin|status)"
            + "|started following you|sent you a (?:friend|follow) request");

    private static final Pattern TEXT_IMPORTANT = words(
            "otp|one[- ]time (?:password|code|pin)|(?:verification|security|login) code"
            + "|passcode|debited|credited|payment|transaction|invoice|receipt|refund(?:ed)?"
            + "|your order|delivered|out for delivery|shipped|booking|appointment"
            + "|due (?:on|date)");

    private static final Pattern TEXT_PROMOTION = words(
            "\\d{1,3} ?% ?(?:off|discount|cashback)"
            + "|(?:flat|get|save|extra|up ?to) (?:up ?to )?(?:rs\\.? ?|\\p{Sc} ?)?"
            + "\\d[\\d,.]* ?%? ?(?:off|cashback)"
            + "|(?:promo|coupon|discount|voucher) codes?|use code"
            + "|(?:limited[- ]time|special|exclusive) (?:offer|deal|sale)s?"
            + "|(?:flash|mega|clearance) sale|sale ends|(?:shop|buy|order) now"
            + "|buy \\d get \\d|free trial");

    private static final Pattern CAMEL_CASE = Pattern.compile("(?<=\\p{Ll})(?=\\p{Lu})");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private NotificationClassifier() {}

    private static Pattern words(String alternatives) {
        return Pattern.compile("\\b(?:" + alternatives + ")\\b");
    }

    static @Adjustment.Types int classify(@NonNull NotificationRecord r) {
        if (!isEligible(r)) {
            return TYPE_OTHER;
        }
        final Notification n = r.getNotification();
        final NotificationChannel channel = r.getChannel();
        final ApplicationInfo appInfo = n.extras.getParcelable(
                Notification.EXTRA_BUILDER_APPLICATION_INFO, ApplicationInfo.class);
        final int appCategory =
                appInfo != null ? appInfo.category : ApplicationInfo.CATEGORY_UNDEFINED;
        return classify(n.category, channel.getId(), channel.getName(), appCategory,
                n.extras.getCharSequence(Notification.EXTRA_TITLE), getText(n.extras));
    }

    private static boolean isEligible(NotificationRecord r) {
        final Notification n = r.getNotification();
        final NotificationChannel channel = r.getChannel();
        return UserHandle.getAppId(r.getUid()) >= Process.FIRST_APPLICATION_UID
                && (n.flags & INELIGIBLE_FLAGS) == 0
                && !n.isFgsOrUij()
                && n.fullScreenIntent == null
                && !n.isMediaNotification()
                && !n.isStyle(Notification.MessagingStyle.class)
                && !n.isStyle(Notification.CallStyle.class)
                && n.extras.getInt(Notification.EXTRA_PROGRESS_MAX) == 0
                && !r.isConversation()
                && !r.isImportanceFixed()
                && !NotificationChannel.SYSTEM_RESERVED_IDS.contains(channel.getId())
                && (channel.getUserLockedFields() & USER_LOCKED_IMPORTANCE) == 0;
    }

    private static @Nullable CharSequence getText(Bundle extras) {
        final CharSequence bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        return bigText != null ? bigText : extras.getCharSequence(Notification.EXTRA_TEXT);
    }

    @VisibleForTesting
    static @Adjustment.Types int classify(@Nullable String category, @Nullable String channelId,
            @Nullable CharSequence channelName, int appCategory, @Nullable CharSequence title,
            @Nullable CharSequence text) {
        if (category != null) {
            switch (category) {
                case Notification.CATEGORY_PROMO:
                    return TYPE_PROMOTION;
                case Notification.CATEGORY_RECOMMENDATION:
                    return TYPE_CONTENT_RECOMMENDATION;
                case Notification.CATEGORY_CALL:
                case Notification.CATEGORY_MISSED_CALL:
                case Notification.CATEGORY_VOICEMAIL:
                case Notification.CATEGORY_MESSAGE:
                case Notification.CATEGORY_EMAIL:
                case Notification.CATEGORY_EVENT:
                case Notification.CATEGORY_REMINDER:
                case Notification.CATEGORY_ALARM:
                case Notification.CATEGORY_STOPWATCH:
                case Notification.CATEGORY_NAVIGATION:
                case Notification.CATEGORY_LOCATION_SHARING:
                case Notification.CATEGORY_TRANSPORT:
                case Notification.CATEGORY_WORKOUT:
                case Notification.CATEGORY_PROGRESS:
                case Notification.CATEGORY_SERVICE:
                case Notification.CATEGORY_SYSTEM:
                case Notification.CATEGORY_STATUS:
                case Notification.CATEGORY_ERROR:
                case Notification.CATEGORY_CAR_EMERGENCY:
                case Notification.CATEGORY_CAR_WARNING:
                case Notification.CATEGORY_CAR_INFORMATION:
                    return TYPE_OTHER;
                default:
                    break;
            }
        }

        final boolean isMediaApp = appCategory == ApplicationInfo.CATEGORY_VIDEO
                || appCategory == ApplicationInfo.CATEGORY_AUDIO;
        final String channel = normalizeChannel(channelId, channelName);
        if (isMediaApp && CHANNEL_MEDIA_APP.matcher(channel).find()) {
            return TYPE_CONTENT_RECOMMENDATION;
        }
        if (CHANNEL_IMPORTANT.matcher(channel).find()) {
            return TYPE_OTHER;
        }

        final String content = normalizeText(title, text);
        if (TEXT_IMPORTANT.matcher(content).find()) {
            return TYPE_OTHER;
        }

        if (CHANNEL_PROMOTION.matcher(channel).find()) {
            return TYPE_PROMOTION;
        }
        if (CHANNEL_RECOMMENDATION.matcher(channel).find()) {
            return TYPE_CONTENT_RECOMMENDATION;
        }
        final boolean isSocialApp = appCategory == ApplicationInfo.CATEGORY_SOCIAL;
        if (Notification.CATEGORY_SOCIAL.equals(category)
                || CHANNEL_SOCIAL.matcher(channel).find()
                || (isSocialApp && (CHANNEL_SOCIAL_APP.matcher(channel).find()
                        || TEXT_SOCIAL.matcher(content).find()))) {
            return TYPE_SOCIAL_MEDIA;
        }
        if (TEXT_PROMOTION.matcher(content).find()) {
            return TYPE_PROMOTION;
        }
        if (appCategory == ApplicationInfo.CATEGORY_NEWS || CHANNEL_NEWS.matcher(channel).find()) {
            return TYPE_NEWS;
        }
        return TYPE_OTHER;
    }

    private static String normalizeChannel(@Nullable String id, @Nullable CharSequence name) {
        final String joined = (id != null ? id : "") + " " + (name != null ? name : "");
        final String split = CAMEL_CASE.matcher(joined).replaceAll(" ");
        return NON_WORD.matcher(split).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    private static String normalizeText(@Nullable CharSequence title, @Nullable CharSequence text) {
        final StringBuilder sb = new StringBuilder();
        append(sb, title);
        sb.append(' ');
        append(sb, text);
        return WHITESPACE.matcher(sb).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    private static void append(StringBuilder sb, @Nullable CharSequence cs) {
        if (cs != null) {
            sb.append(cs, 0, Math.min(cs.length(), MAX_TEXT_LENGTH));
        }
    }
}
