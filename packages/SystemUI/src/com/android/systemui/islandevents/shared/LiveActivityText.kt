/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.islandevents.shared

enum class LiveActivityType {
    Navigation,
    Delivery,
    Ride,
}

enum class LiveManeuver {
    Straight,
    Left,
    Right,
    SlightLeft,
    SlightRight,
    SharpLeft,
    SharpRight,
    UTurn,
    Roundabout,
    Merge,
    Arrive,
}

enum class LiveStage {
    Confirmed,
    Preparing,
    OnTheWay,
    Delivered,
    Finding,
    PickingUp,
    InTrip,
    Arrived,
}

data class LiveActivityText(
    val headline: String,
    val detail: String = "",
    val distance: String? = null,
    val duration: String? = null,
    val arrival: String? = null,
    val remaining: String? = null,
    val maneuver: LiveManeuver? = null,
    val stage: LiveStage? = null,
    val isParcel: Boolean = false,
    val plate: String? = null,
    val pin: String? = null,
) {
    val eta: String?
        get() = duration ?: arrival
}

object LiveActivityParser {
    private val RIDE_PACKAGES =
        setOf(
            "com.ubercab",
            "me.lyft.android",
            "com.olacabs.customer",
            "com.rapido.passenger",
            "sinet.startup.inDriver",
            "ee.mtakso.client",
            "com.careem.acma",
            "com.didiglobal.passenger",
            "com.cabify.rider",
            "taxi.android.client",
            "in.juspay.nammayatri",
        )
    private val DELIVERY_PACKAGES =
        setOf(
            "com.ubercab.eats",
            "com.dd.doordash",
            "com.grubhub.android",
            "com.postmates.android",
            "com.instacart.client",
            "com.deliveroo.orderapp",
            "com.global.foodpanda.android",
            "com.glovo",
            "com.wolt.android",
            "com.justeat.app.uk",
            "com.takeaway.android",
            "com.talabat",
            "com.grability.rappi",
            "br.com.brainweb.ifood",
            "com.bolt.deliveryclient",
            "com.dominospizza",
            "com.application.zomato",
            "in.swiggy.android",
            "com.grofers.customerapp",
            "com.zeptoconsumerapp",
            "com.bigbasket.mobileapp",
            "com.amazon.mShop.android.shopping",
            "in.amazon.mShop.android.shopping",
            "com.flipkart.android",
        )
    private val MIXED_PACKAGES =
        setOf("com.grabtaxi.passenger", "com.gojek.app", "ru.yandex.taxi")

    private const val START = """(?<![\p{L}\d.,:])"""
    private const val END = """(?!\p{L})"""
    private const val NUMBER = """\d+(?:[.,]\d+)?"""
    private const val RANGE = """\d+(?:\s?[-–]\s?\d+)?"""
    private const val HOURS = """(?:hours?|hrs?|h)"""
    private const val MINUTES = """(?:minutes?|mins?|мин)"""

    private val DISTANCE =
        Regex(
            """$START(?:$NUMBER\s?(?:km|kilomet(?:er|re)s?|miles?|mi|feet|ft|yards?|yds?|met(?:er|re)s?|m|км|м)$END|$NUMBER\s?(?:公里|千米|米))""",
            RegexOption.IGNORE_CASE,
        )
    private val DURATION =
        Regex(
            """$START(?:$RANGE\s?$HOURS$END(?:\.?\s?\d+\s?$MINUTES$END)?|$RANGE\s?$MINUTES$END|$RANGE\s?分钟?)""",
            RegexOption.IGNORE_CASE,
        )
    private val CLOCK =
        Regex(
            """(?<![\d:])(?:[01]?\d|2[0-3]):[0-5]\d(?![\d:])(?:\s?(?:[ap]m$END|[ap]\.m\.?$END))?""",
            RegexOption.IGNORE_CASE,
        )
    private val PIN = Regex("""\b(?:otp|pin|code)\b\D{0,6}(\d{4,6})(?!\d)""", RegexOption.IGNORE_CASE)
    private val PLATE =
        Regex("""(?<![\p{L}\p{N}])[A-Z0-9]{1,4}(?:[ -]?[A-Z0-9]{1,4}){1,3}(?![\p{L}\p{N}:])""")
    private val PLATE_LABEL = Regex("""\b(?:ETA|PIN|OTP|CODE|AM|PM)\b""")
    private val SPACES = Regex("""[\s\u00A0\u202F\u2009]+""")
    private const val SEPARATORS = "·•:–—-|,"

    private fun words(pattern: String) =
        Regex("""(?<!\p{L})(?:$pattern)(?!\p{L})""", RegexOption.IGNORE_CASE)

    private val DELIVERY_WORDS =
        words(
            "orders?|deliver(?:y|ed|ing|ies)?|couriers?|restaurants?|parcels?|packages?|" +
                "shipments?|groceries|kitchen|food|valet"
        )
    private val PARCEL_WORDS = words("parcels?|packages?|shipments?|shipped|in transit")
    private val RIDE_WORDS =
        words(
            "rides?|drivers?|trips?|cabs?|taxis?|captain|pick-?up|drop-?off|passengers?|" +
                "license plate|chauffeur"
        )

    private val DELIVERY_STAGES =
        listOf(
            LiveStage.Delivered to
                words(
                    """(?<!be )delivered(?!\s(?:by|in|at|before|within|between|around))|""" +
                        "(?:has|have) arrived|enjoy your (?:meal|food|order)"
                ),
            LiveStage.OnTheWay to
                words(
                    "on (?:the|its|their|his|her) way|out for delivery|picked up|en route|" +
                        "heading (?:to|your)|arriving|nearby|almost (?:here|there)|" +
                        "around the corner|delivering|in transit"
                ),
            LiveStage.Preparing to
                words(
                    "prepar(?:e|ed|es|ing)|cooking|in the kitchen|pack(?:ed|ing)|being made|" +
                        "ready for (?:pick-?up|collection)|processing"
                ),
            LiveStage.Confirmed to words("confirm(?:ed|ing)|received|placed|accepted"),
        )
    private val RIDE_STAGES =
        listOf(
            LiveStage.Finding to
                words("finding|searching|looking for|matching|connecting you|requesting"),
            LiveStage.Arrived to
                words("(?:has|have|is) (?:arrived|here|waiting|outside)|arrived|meet your driver"),
            LiveStage.InTrip to
                words(
                    "on (?:your|the|a) trip|trip in progress|heading to|dropping|drop-?off|" +
                        "enjoy your ride|on your way|until destination|ride in progress"
                ),
            LiveStage.PickingUp to
                words(
                    "arriv(?:es|ing)|on (?:the|their|his|her) way|pick(?:ing)?(?: you)?[- ]?up|" +
                        "away|en route"
                ),
        )
    private val MANEUVERS =
        listOf(
            LiveManeuver.UTurn to words("(?:make a )?u-?turn"),
            LiveManeuver.Roundabout to words("roundabout|traffic circle|rotary"),
            LiveManeuver.SharpLeft to words("sharp left"),
            LiveManeuver.SharpRight to words("sharp right"),
            LiveManeuver.SlightLeft to words("(?:slight|keep|bear|stay)(?: to the)? left"),
            LiveManeuver.SlightRight to words("(?:slight|keep|bear|stay)(?: to the)? right"),
            LiveManeuver.Merge to words("merge"),
            LiveManeuver.Left to words("left"),
            LiveManeuver.Right to words("right"),
            LiveManeuver.Arrive to words("arrive|arrived|destination"),
            LiveManeuver.Straight to words("straight|continue|head|follow"),
        )

    fun classify(
        packageName: String,
        isNavigationCategory: Boolean,
        isStructured: Boolean,
        texts: List<String>,
    ): LiveActivityType? {
        val known =
            packageName in DELIVERY_PACKAGES ||
                packageName in RIDE_PACKAGES ||
                packageName in MIXED_PACKAGES
        if (!known && isNavigationCategory) return LiveActivityType.Navigation
        if (!known && !isStructured) return null
        val content = texts.map(::clean).filter { it.isNotEmpty() }
        val hasTiming = content.any { DURATION.containsMatchIn(it) || CLOCK.containsMatchIn(it) }
        val delivery = content.sumOf { DELIVERY_WORDS.findAll(it).count() }
        val ride = content.sumOf { RIDE_WORDS.findAll(it).count() }
        val relevant = isNavigationCategory || isStructured || hasTiming || delivery + ride > 0
        return when {
            known && !relevant -> null
            packageName in DELIVERY_PACKAGES -> LiveActivityType.Delivery
            packageName in RIDE_PACKAGES -> LiveActivityType.Ride
            delivery + ride == 0 -> LiveActivityType.Ride.takeIf { known }
            delivery >= ride -> LiveActivityType.Delivery
            else -> LiveActivityType.Ride
        }
    }

    fun parse(
        type: LiveActivityType,
        shortText: String,
        title: String,
        text: String,
        subText: String,
        bigText: String,
        appName: String,
        progress: Float?,
    ): LiveActivityText {
        val short = clean(shortText)
        val heading = clean(title)
        val body = clean(text)
        val sub = clean(subText)
        val big = clean(bigText)
        return if (type == LiveActivityType.Navigation) {
            parseNavigation(short, heading, body, sub, big, appName)
        } else {
            parseJourney(type, short, heading, body, sub, big, appName, progress)
        }
    }

    private fun parseNavigation(
        short: String,
        heading: String,
        body: String,
        sub: String,
        big: String,
        appName: String,
    ): LiveActivityText {
        val summary = listOf(sub, body, heading, big).firstOrNull(::isTiming)
        val duration = summary?.let { DURATION.find(it)?.value }
        val arrival = summary?.let { CLOCK.find(it)?.value }
        val guidance = listOf(heading, body).filter { it.isNotEmpty() && it != summary }
        val distance =
            DISTANCE.find(short)?.value
                ?: guidance.firstNotNullOfOrNull { DISTANCE.find(it)?.value }
        val lines =
            guidance.map { stripPrefix(stripPrefix(it, short), distance) }.filter { it.isNotEmpty() }
        val headline = lines.firstOrNull() ?: summary ?: appName
        return LiveActivityText(
            headline = headline,
            detail = lines.drop(1).firstOrNull { it != headline }.orEmpty(),
            distance = distance,
            duration = duration ?: DURATION.find(short)?.value,
            arrival = arrival,
            remaining = summary?.let { DISTANCE.find(it)?.value },
            maneuver = lines.firstNotNullOfOrNull(::maneuver),
        )
    }

    private fun parseJourney(
        type: LiveActivityType,
        short: String,
        heading: String,
        body: String,
        sub: String,
        big: String,
        appName: String,
        progress: Float?,
    ): LiveActivityText {
        val lines = listOf(heading, body, sub, big).filter { it.isNotEmpty() }
        val sources = listOf(short) + lines
        val headline = lines.firstOrNull() ?: appName
        val stages = if (type == LiveActivityType.Delivery) DELIVERY_STAGES else RIDE_STAGES
        val ride = type == LiveActivityType.Ride
        return LiveActivityText(
            headline = headline,
            detail = lines.drop(1).firstOrNull { it != headline }.orEmpty(),
            duration = sources.firstNotNullOfOrNull { DURATION.find(it)?.value },
            arrival = sources.firstNotNullOfOrNull { CLOCK.find(it)?.value },
            stage =
                lines.firstNotNullOfOrNull { line ->
                    stages.firstOrNull { (_, words) -> words.containsMatchIn(line) }?.first
                } ?: progress?.let { stageAt(type, it) },
            isParcel = !ride && lines.any { PARCEL_WORDS.containsMatchIn(it) },
            plate = if (ride) lines.firstNotNullOfOrNull(::plate) else null,
            pin = lines.firstNotNullOfOrNull { PIN.find(it)?.groupValues?.get(1) },
        )
    }

    private fun stageAt(type: LiveActivityType, progress: Float): LiveStage? =
        when {
            type != LiveActivityType.Delivery -> null
            progress < 0.25f -> LiveStage.Confirmed
            progress < 0.5f -> LiveStage.Preparing
            progress < 0.99f -> LiveStage.OnTheWay
            else -> LiveStage.Delivered
        }

    private fun isTiming(value: String): Boolean =
        DURATION.containsMatchIn(value) || CLOCK.containsMatchIn(value)

    private fun maneuver(value: String): LiveManeuver? =
        MANEUVERS.firstOrNull { (_, words) -> words.containsMatchIn(value) }?.first

    private fun plate(value: String): String? =
        PLATE.findAll(value)
            .map { it.value }
            .firstOrNull { candidate ->
                candidate.count { it.isLetterOrDigit() } in 5..10 &&
                    candidate.count { it.isDigit() } >= 2 &&
                    candidate.count { it.isLetter() } >= 2 &&
                    !isTiming(candidate) &&
                    !DISTANCE.containsMatchIn(candidate) &&
                    !PLATE_LABEL.containsMatchIn(candidate)
            }

    private fun stripPrefix(value: String, prefix: String?): String {
        if (prefix.isNullOrEmpty() || !value.startsWith(prefix, ignoreCase = true)) return value
        val rest = value.substring(prefix.length)
        if (rest.isNotEmpty() && rest.first().isLetterOrDigit()) return value
        return rest.trimStart { it.isWhitespace() || it in SEPARATORS }
    }

    private fun clean(value: String): String = value.replace(SPACES, " ").trim()
}
