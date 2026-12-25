/*
 * SPDX-FileCopyrightText: 2026 ASCP OS
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.linkcleaner;

import android.net.Uri;

import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Site specific rules that keep only the parts of a link the site needs. */
final class BuiltinRules {

    private static final int MAX_UNWRAP_HOPS = 3;
    private static final Pattern TRAILING_ID = Pattern.compile("/[0-9]+/?$");
    private static final Pattern MOZILLA_OUTGOING_PATH =
            Pattern.compile("^/v1/[0-9a-fA-F]+/(.+)$");

    static final class Result {
        final String url;
        final boolean strictAllowlist;

        Result(String url, boolean strictAllowlist) {
            this.url = url;
            this.strictAllowlist = strictAllowlist;
        }
    }

    private static final class Rule {
        final Pattern host;
        final Pattern path;
        final Pattern query;
        final UnaryOperator<String> action;
        final boolean strictAllowlist;

        Rule(Pattern host, Pattern path, Pattern query, UnaryOperator<String> action,
                boolean strictAllowlist) {
            this.host = host;
            this.path = path;
            this.query = query;
            this.action = action;
            this.strictAllowlist = strictAllowlist;
        }

        boolean matches(String lowerHost, String uriPath, String uriQuery) {
            if (!this.host.matcher(lowerHost).matches()) {
                return false;
            }
            if (path != null) {
                if (uriPath == null || !path.matcher(uriPath).matches()) {
                    return false;
                }
            }
            if (query != null) {
                return uriQuery != null && query.matcher(uriQuery).matches();
            }
            return true;
        }
    }

    static String extractRedirects(String url) {
        String result = url;
        for (int hop = 0; hop < MAX_UNWRAP_HOPS; hop++) {
            final Uri uri = Uri.parse(result);
            final String rawHost = uri.getHost();
            if (rawHost == null) {
                break;
            }
            final String lowerHost = rawHost.toLowerCase(Locale.ROOT);
            final String uriPath = uri.getPath();
            final String uriQuery = uri.getQuery();
            String unwrapped = result;
            for (Rule rule : REDIRECT_RULES) {
                if (rule.matches(lowerHost, uriPath, uriQuery)) {
                    unwrapped = rule.action.apply(result);
                    break;
                }
            }
            if (unwrapped.equals(result)) {
                break;
            }
            result = unwrapped;
        }
        return result;
    }

    static Result apply(String url) {
        final Uri uri = Uri.parse(url);
        final String rawHost = uri.getHost();
        if (rawHost == null) {
            return new Result(url, false);
        }
        final String lowerHost = rawHost.toLowerCase(Locale.ROOT);
        final String uriPath = uri.getPath();
        final String uriQuery = uri.getQuery();
        for (Rule rule : RULES) {
            if (rule.matches(lowerHost, uriPath, uriQuery)) {
                return new Result(rule.action.apply(url), rule.strictAllowlist);
            }
        }
        return new Result(url, false);
    }

    static String process(String url) {
        return apply(extractRedirects(url)).url;
    }

    private static Rule strictRule(String host, String path, String query,
            UnaryOperator<String> action) {
        return new Rule(Pattern.compile(host), path != null ? Pattern.compile(path) : null,
                query != null ? Pattern.compile(query) : null, action, true);
    }

    private static Rule partialRule(String host, String path, String query,
            UnaryOperator<String> action) {
        return new Rule(Pattern.compile(host), path != null ? Pattern.compile(path) : null,
                query != null ? Pattern.compile(query) : null, action, false);
    }

    private static UnaryOperator<String> retain(String names) {
        final Pattern pattern = Pattern.compile(names);
        return url -> UriUtils.filterQueryParameters(url,
                name -> pattern.matcher(name).matches());
    }

    private static UnaryOperator<String> remove(String names) {
        final Pattern pattern = Pattern.compile(names);
        return url -> UriUtils.filterQueryParameters(url,
                name -> !pattern.matcher(name).matches());
    }

    private static UnaryOperator<String> extract(String... names) {
        return url -> {
            final Uri uri = Uri.parse(url);
            if (!uri.isHierarchical()) {
                return url;
            }
            for (String name : names) {
                final String value = uri.getQueryParameter(name);
                if (UriUtils.isValidHttpUrl(value)) {
                    return value;
                }
            }
            return url;
        };
    }

    private static String clearTrailingId(String url) {
        final Uri uri = Uri.parse(url);
        final String encodedPath = uri.getEncodedPath();
        if (encodedPath == null) {
            return url;
        }
        final String modifiedPath = TRAILING_ID.matcher(encodedPath).replaceFirst("");
        if (modifiedPath.equals(encodedPath)) {
            return url;
        }
        return uri.buildUpon().encodedPath(modifiedPath).build().toString();
    }

    private static String unwrapMozillaOutgoing(String url) {
        final Uri uri = Uri.parse(url);
        final String encodedPath = uri.getEncodedPath();
        if (encodedPath == null) {
            return url;
        }
        final Matcher matcher = MOZILLA_OUTGOING_PATH.matcher(encodedPath);
        if (!matcher.matches()) {
            return url;
        }
        final String decoded = Uri.decode(matcher.group(1));
        return UriUtils.isValidHttpUrl(decoded) ? decoded : url;
    }

    private static final List<Rule> REDIRECT_RULES = List.of(
            // DeviantArt
            partialRule("^(www\\.)?deviantart\\.com$", ".*/outgoing/?", ".*\\burl=.+",
                    extract("url")),

            // Douban redirect
            partialRule("^www\\.douban\\.com$", "/link2/?", ".*\\burl=.+",
                    extract("url")),

            // Facebook redirect
            partialRule("^l[a-z]?\\.facebook\\.com$", "/l\\.php", ".*\\bu=.+",
                    extract("u")),

            // Google redirect
            partialRule("^(www\\.)?google\\.(com|com\\.br|co\\.uk|de|fr|it|es|ca|com\\.au|co\\.jp)$",
                    "/url", ".*\\b(url|q)=.+",
                    extract("url", "q")),

            // Instagram redirect
            partialRule("^l\\.instagram\\.com$", null, ".*\\bu=.+",
                    extract("u")),

            // Mozilla outgoing
            partialRule("^outgoing\\.prod\\.mozaws\\.net$", "/v1/[0-9a-fA-F]+/.+", null,
                    BuiltinRules::unwrapMozillaOutgoing),

            // Reddit redirect
            partialRule("^(out|click)\\.reddit\\.com$", null, ".*\\burl=.+",
                    extract("url")),

            // Zhihu redirect
            partialRule("^link\\.zhihu\\.com$", null, ".*\\btarget=.+",
                    extract("target")));

    // Specific path rules must appear before generic rules for the same host.
    private static final List<Rule> RULES = List.of(
            // Airbnb
            strictRule("^(www\\.)?airbnb\\.(com|com\\.br|ca|co\\.uk|de|fr|es|it)$", null, null,
                    UriUtils::clearQuery),

            // AliExpress
            strictRule("^(.+\\.)?aliexpress\\.(com|us|ru)$", null, null,
                    retain("^(item|productId|product_id|SearchText)$")),

            // Amazon — search (must precede generic Amazon rule)
            strictRule("^(www\\.)?amazon\\.(com|com\\.br|ca|cn|de|es|fr|it|nl|co\\.uk|co\\.jp|com\\.au|in|com\\.mx|sg)$",
                    "/s/?", null,
                    retain("^(k|keywords|field-keywords|i|rh|url|page)$")),

            // Amazon
            strictRule("^(www\\.)?amazon\\.(com|com\\.br|ca|cn|de|es|fr|it|nl|co\\.uk|co\\.jp|com\\.au|in|com\\.mx|sg)$",
                    null, null,
                    retain("^(dp|gp|ASIN|asin|productId|keywords|field-keywords|url|k)$")),

            // Americanas
            strictRule("^(www\\.)?americanas\\.com\\.br$", null, null,
                    UriUtils::clearQuery),

            // Apple Music
            strictRule("^(music|itunes)\\.apple\\.com$", null, null,
                    retain("^(i|ls|app|mt|uo)$")),

            // Ars Technica
            strictRule("^(www\\.)?arstechnica\\.com$", null, null,
                    UriUtils::clearQuery),

            // Asana
            strictRule("^app\\.asana\\.com$", null, null,
                    UriUtils::clearQuery),

            // StackExchange network (strip only the trailing share user ID in /q/<id>/<uid> or /a/<id>/<uid>)
            partialRule("^(.+\\.)?(stackexchange|askubuntu|serverfault|stackoverflow|superuser)\\.com$",
                    "/[aq]/[0-9]+/[0-9]+/?", null,
                    BuiltinRules::clearTrailingId),

            // BBC
            strictRule("^(www\\.)?(bbc\\.com|bbc\\.co\\.uk)$", null, null,
                    UriUtils::clearQuery),

            // Best Buy
            strictRule("^(www\\.)?bestbuy\\.(com|ca)$", null, null,
                    retain("^(skuId|id|productId)$")),

            // Bilibili
            strictRule("^(www\\.)?(bilibili\\.com|b23\\.tv)$", null, null,
                    UriUtils::clearQuery),

            // Bing
            strictRule("^(www\\.)?bing\\.(com|co\\.uk|de|fr|it|es)$", null, null,
                    retain("^(q|first|count|filters)$")),

            // Bluesky
            strictRule("^(www\\.)?(bsky\\.app|bluesky\\.app)$", null, null,
                    UriUtils::clearQuery),

            // Booking.com
            strictRule("^(www\\.)?booking\\.com$", null, null,
                    retain("^(hotel_id|checkin|checkout|group_adults|group_children)$")),

            // Canva
            strictRule("^(.+\\.)?canva\\.com$", null, null,
                    UriUtils::clearQuery),

            // CNET
            strictRule("^(www\\.)?cnet\\.com$", null, null,
                    UriUtils::clearQuery),

            // CNN
            strictRule("^(www\\.)?(cnn\\.com|edition\\.cnn\\.com)$", null, null,
                    UriUtils::clearQuery),

            // Coursera
            strictRule("^(www\\.)?coursera\\.org$", null, null,
                    retain("^(specialization|courseId)$")),

            // Daily Coding Problem
            strictRule("^(www\\.)?dailycodingproblem\\.com$", null, null,
                    UriUtils::clearQuery),

            // Dailymotion
            strictRule("^(www\\.)?dailymotion\\.com$", null, null,
                    UriUtils::clearQuery),

            // Deezer
            strictRule("^(www\\.)?deezer\\.com$", null, null,
                    UriUtils::clearQuery),

            // Discord
            strictRule("^(www\\.)?discord\\.(com|gg)$", null, null,
                    UriUtils::clearQuery),

            // Docker Hub
            strictRule("^(www\\.)?hub\\.docker\\.com$", null, null,
                    UriUtils::clearQuery),

            // DuckDuckGo
            strictRule("^(www\\.)?duckduckgo\\.com$", null, null,
                    retain("^(q|t|ia|iax)$")),

            // eBay
            strictRule("^(www\\.)?ebay\\.(com|com\\.br|ca|co\\.uk|de|fr|it|es|com\\.au)$", null, null,
                    retain("^(item|itm|id|var|hash|_nkw)$")),

            // edX
            strictRule("^(www\\.)?edx\\.org$", null, null,
                    UriUtils::clearQuery),

            // Epic Games
            strictRule("^(www\\.)?epicgames\\.com$", null, null,
                    UriUtils::clearQuery),

            // Etsy
            strictRule("^(www\\.)?etsy\\.com$", null, null,
                    retain("^(listing_id|q)$")),

            // Expedia
            strictRule("^(www\\.)?expedia\\.(com|com\\.br|ca|co\\.uk)$", null, null,
                    retain("^(destination|d1|d2|adults|children)$")),

            // Facebook
            strictRule("^(www\\.)?(facebook|fb|m\\.facebook)\\.com$", null, null,
                    retain("^(v|story_fbid|id|set|type)$")),

            // Figma
            strictRule("^(www\\.)?figma\\.com$", null, null,
                    retain("^(node-id|mode|t)$")),

            // Flickr
            strictRule("^(www\\.)?flickr\\.com$", null, null,
                    UriUtils::clearQuery),

            // GitHub
            strictRule("^(www\\.)?github\\.com$", null, null,
                    retain("^(tab|q|type|language|page|sort|direction|state|path|w|plain|since|until|l)$")),

            // GitLab
            strictRule("^(.+\\.)?gitlab\\.(com|io)$", null, null,
                    retain("^(ref|search|page)$")),

            // Globo.com
            strictRule("^(.+\\.)?(globo\\.com|g1\\.globo\\.com|oglobo\\.globo\\.com)$", null, null,
                    UriUtils::clearQuery),

            // GOG
            strictRule("^(www\\.)?gog\\.com$", null, null,
                    UriUtils::clearQuery),

            // Google Search (scoped to /search so Maps/Translate/etc. are not broken)
            strictRule("^(www\\.)?google\\.(com|com\\.br|co\\.uk|de|fr|it|es|ca|com\\.au|co\\.jp)$",
                    "/search/?", null,
                    retain("^(q|hl|lr|ie|num|start|tbm|tbs|udm)$")),

            // Google Forms (must precede generic docs.google.com rule)
            strictRule("^docs\\.google\\.com$", "/forms/.*", null,
                    retain("^(viewform|embedded)$")),

            // Google Docs/Sheets/Slides
            strictRule("^docs\\.google\\.com$", null, null,
                    retain("^(id|edit|copy)$")),

            // HH.ru
            strictRule("^(www\\.)?hh\\.ru$", null, null,
                    UriUtils::clearQuery),

            // Hotels.com
            strictRule("^(www\\.)?hotels\\.com$", null, null,
                    retain("^(hotelId|pos|locale)$")),

            // IMDb
            strictRule("^(www\\.)?imdb\\.com$", null, null,
                    retain("^(s|q)$")),

            // Imgur
            strictRule("^(www\\.)?imgur\\.(com|io)$", null, null,
                    UriUtils::clearQuery),

            // Indeed
            strictRule("^(www\\.)?indeed\\.(com|com\\.br|ca|co\\.uk)$", null, null,
                    retain("^(jk|q|l)$")),

            // Instagram
            strictRule("^(www\\.)?instagram\\.com$", null, null,
                    UriUtils::clearQuery),

            // Khan Academy
            strictRule("^(www\\.)?khanacademy\\.org$", null, null,
                    UriUtils::clearQuery),

            // LinkedIn
            partialRule("^(.+\\.)?(linkedin\\.com|lnkd\\.in)$", null, null,
                    remove("^(li_fat_id|trk|trkInfo|utm_.+|ref|tracking.*|original.*|context.*)$")),

            // Magalu
            strictRule("^(www\\.)?magazineluiza\\.com\\.br$", null, null,
                    UriUtils::clearQuery),

            // Mastodon
            strictRule("^(www\\.)?mastodon\\..+$", null, null,
                    UriUtils::clearQuery),

            // MDN
            strictRule("^developer\\.mozilla\\.org$", null, null,
                    UriUtils::clearQuery),

            // Medium
            strictRule("^(.+\\.)?(medium\\.com|towardsdatascience\\.com)$", null, null,
                    retain("^(postPublishedType)$")),

            // Mercado Livre
            strictRule("^(www\\.)?mercado(libre|livre)\\.(com\\.ar|com\\.br|com\\.mx|cl|co|com\\.uy|com\\.ve)$",
                    null, null,
                    retain("^(item_id|id|oid|deal_id|promotion_id|q)$")),

            // Miro
            strictRule("^(www\\.)?miro\\.com$", null, null,
                    UriUtils::clearQuery),

            // Mozilla
            strictRule("^(www\\.)?mozilla\\.org$", null, null,
                    retain("^(as|client|channel)$")),

            // MyAnimeList
            strictRule("^(www\\.)?myanimelist\\.net$", null, null,
                    UriUtils::clearQuery),

            // Net Parade
            strictRule("^(www\\.)?net-parade\\.it$", null, null,
                    UriUtils::clearQuery),

            // Netflix
            strictRule("^(www\\.)?netflix\\.com$", null, null,
                    retain("^(title|s|t)$")),

            // Netshoes
            strictRule("^(www\\.)?netshoes\\.com\\.br$", null, null,
                    UriUtils::clearQuery),

            // Newegg
            strictRule("^(www\\.)?newegg\\.(com|ca)$", null, null,
                    retain("^(Item|N|D)$")),

            // New York Times
            strictRule("^(www\\.)?nytimes\\.com$", null, null,
                    UriUtils::clearQuery),

            // Notion
            strictRule("^(.+\\.)?notion\\.(so|site)$", null, null,
                    retain("^([pv])$")),

            // npm
            strictRule("^(www\\.)?npmjs\\.(com|org)$", null, null,
                    UriUtils::clearQuery),

            // Pinterest
            strictRule("^(.+\\.)?(pinterest\\.com|pin\\.it)$", null, null,
                    retain("^(pin_id|url)$")),

            // Prvnizpravy
            strictRule("^(www\\.)?prvnizpravy\\.cz$", null, null,
                    UriUtils::clearQuery),

            // PyPI
            strictRule("^(www\\.)?pypi\\.org$", null, null,
                    UriUtils::clearQuery),

            // Quora
            strictRule("^(www\\.)?quora\\.com$", null, null,
                    retain("^(share|ch)$")),

            // ReadDC
            strictRule("^(www\\.)?readdc\\.com$", null, null,
                    UriUtils::clearQuery),

            // Reddit
            strictRule("^(www\\.)?(reddit\\.com|redd\\.it|old\\.reddit\\.com)$", null, null,
                    retain("^(context|sort|q|t)$")),

            // Reuters
            strictRule("^(www\\.)?reuters\\.com$", null, null,
                    UriUtils::clearQuery),

            // Rotten Tomatoes
            strictRule("^(www\\.)?rottentomatoes\\.com$", null, null,
                    UriUtils::clearQuery),

            // Shein
            strictRule("^(www\\.)?shein\\.com(\\.br)?$", null, null,
                    retain("^(goods_id|url_from)$")),

            // Shopee
            strictRule("^(.+\\.)?shopee\\.(com\\.br|com|sg|my|ph|th|vn|tw|co\\.id)$", null, null,
                    UriUtils::clearQuery),

            // Shutterstock
            strictRule("^(www\\.)?shutterstock\\.com$", null, null,
                    UriUtils::clearQuery),

            // Skyscanner
            strictRule("^(www\\.)?skyscanner\\.(com|com\\.br|net)$", null, null,
                    UriUtils::clearQuery),

            // Snapchat
            strictRule("^(www\\.)?(snapchat\\.com|t\\.snapchat\\.com)$", null, null,
                    UriUtils::clearQuery),

            // SoundCloud
            strictRule("^(www\\.)?(soundcloud\\.com|on\\.soundcloud\\.com)$", null, null,
                    UriUtils::clearQuery),

            // SourceForge
            strictRule("^(www\\.)?sourceforge\\.net$", "/projects/.+/files/.+/download/?", null,
                    UriUtils::clearQuery),

            // Spotify
            strictRule("^(open\\.)?(spotify\\.com|spotify\\.link)$", null, null,
                    retain("^(context|play)$")),

            // Steam
            strictRule("^(www\\.)?store\\.steampowered\\.com$", null, null,
                    retain("^(id|appid)$")),

            // Steam Community
            strictRule("^(www\\.)?steamcommunity\\.com$", null, null,
                    UriUtils::clearQuery),

            // Substack
            strictRule("^(.+\\.)?substack\\.com$", null, null,
                    retain("^(token|publication_id)$")),

            // Taobao / Tmall
            strictRule("^(.+\\.)?(taobao|tmall)\\.com$", null, null,
                    retain("^(id|item_id|q)$")),

            // Target
            strictRule("^(www\\.)?target\\.com$", null, null,
                    UriUtils::clearQuery),

            // Tchibo
            strictRule("^(www\\.)?tchibo\\.de$", null, null,
                    UriUtils::clearQuery),

            // TechCrunch
            strictRule("^(www\\.)?techcrunch\\.com$", null, null,
                    UriUtils::clearQuery),

            // Telegram
            strictRule("^t\\.me$", null, null,
                    retain("^(start|startapp|text|startgroup|startchannel)$")),

            // Temu
            strictRule("^(.+\\.)?temu\\.com(\\.br)?$", null, null,
                    UriUtils::clearQuery),

            // The Guardian
            strictRule("^(www\\.)?theguardian\\.com$", null, null,
                    UriUtils::clearQuery),

            // The Verge
            strictRule("^(www\\.)?theverge\\.com$", null, null,
                    UriUtils::clearQuery),

            // Threads
            strictRule("^(www\\.)?threads\\.net$", null, null,
                    UriUtils::clearQuery),

            // TikTok
            strictRule("^(www\\.)?(tiktok\\.com|vm\\.tiktok\\.com|vt\\.tiktok\\.com)$", null, null,
                    UriUtils::clearQuery),

            // TripAdvisor
            strictRule("^(www\\.)?tripadvisor\\.(com|com\\.br|co\\.uk|de|fr|it|es)$", null, null,
                    retain("^([gd])$")),

            // Trello
            strictRule("^(www\\.)?trello\\.com$", null, null,
                    UriUtils::clearQuery),

            // Tweakers
            strictRule("^(www\\.)?tweakers\\.net$", null, null,
                    UriUtils::clearQuery),

            // Twitch
            strictRule("^(www\\.)?twitch\\.tv$", null, null,
                    UriUtils::clearQuery),

            // Twitter t.co shortener
            strictRule("^t\\.co$", null, null,
                    UriUtils::clearQuery),

            // Udemy
            strictRule("^(.+\\.)?udemy\\.com$", null, null,
                    retain("^(couponCode)$")),

            // Unsplash
            strictRule("^(www\\.)?unsplash\\.com$", null, null,
                    UriUtils::clearQuery),

            // UOL
            strictRule("^(.+\\.)?uol\\.com\\.br$", null, null,
                    UriUtils::clearQuery),

            // Vimeo
            strictRule("^(www\\.)?(vimeo\\.com|player\\.vimeo\\.com)$", null, null,
                    retain("^(h|app_id)$")),

            // Vivaldi
            strictRule("^(www\\.)?vivaldi\\.(com|net)$", null, null,
                    UriUtils::clearQuery),

            // VK
            strictRule("^(www\\.)?(vk\\.com|vkontakte\\.ru)$", null, null,
                    retain("^(w|z|id)$")),

            // Walmart
            strictRule("^(www\\.)?walmart\\.(com|com\\.br|ca)$", null, null,
                    retain("^(id|athcpid|ip|selectedSellerId)$")),

            // WhatsApp
            strictRule("^(api\\.)?(whatsapp\\.com|wa\\.me)$", null, null,
                    retain("^(phone|text|app)$")),

            // Wikipedia
            strictRule("^([a-z]{2,3}\\.)?wikipedia\\.org$", null, null,
                    retain("^(oldid|diff|title|action)$")),

            // Yandex
            strictRule("^(www\\.)?yandex\\.(ru|com)$", null, null,
                    retain("^(text|lr)$")),

            // Yelp
            strictRule("^(www\\.)?yelp\\.(com|com\\.br|ca|co\\.uk)$", null, null,
                    UriUtils::clearQuery),

            // Youku
            strictRule("^(www\\.)?youku\\.com$", null, null,
                    UriUtils::clearQuery),

            // YouTube
            strictRule("^(youtu\\.be|((www|music|m)\\.)?youtube\\.com)$", null, null,
                    retain("^(v|list|t|index|time_continue|start|search_query)$")),

            // X (Twitter)
            strictRule("^(www\\.)?(twitter|x)\\.com$", null, null,
                    retain("^(lang|reply_to|q|f)$")));

    private BuiltinRules() {
    }
}
