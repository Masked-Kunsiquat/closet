package com.closet.features.recommendations.engine

import com.closet.core.data.weather.WarmthLevel
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A requirement the day places on an outfit. Declared in priority order, most important first;
 * that order is the greedy keep order when relaxation drops what it cannot satisfy.
 */
enum class Requirement { OCCASION, FOOTWEAR, WARMTH, RAIN, NOT_TOO_WARM }

/**
 * What the day asks of an outfit.
 *
 * @property active        The requirements in force today.
 * @property occasion      The chosen occasion, or null.
 * @property warmthNeedClo Insulation the outfit needs (clo), or null when no temperature is known.
 * @property lowC          The day's low (falls back to the high), or null when unknown.
 * @property highC         The day's high (falls back to the low), or null when unknown.
 */
data class DayPlan(
    val active: Set<Requirement>,
    val occasion: EngineOccasion?,
    val warmthNeedClo: Double?,
    val lowC: Double?,
    val highC: Double?,
) {
    companion object {
        val NONE = DayPlan(emptySet(), null, null, null, null)
    }
}

/**
 * The app's own warmth model. Its values are calibrated for this app and are not copied from the
 * recommendation scoreboard's warmth table.
 */
object Warmth {
    /**
     * Calibrated insulation per level, in clo. The ordering follows the ASHRAE garment insulation
     * values cited in `ItemWarmth`; the absolute values are chosen so that a sweater suffices at
     * 10 C and a coat at 0 C.
     */
    fun clo(level: WarmthLevel): Double = when (level) {
        WarmthLevel.NONE -> 0.0
        WarmthLevel.LIGHT -> 0.25
        WarmthLevel.MEDIUM -> 0.45
        WarmthLevel.WARM -> 0.75
        WarmthLevel.HEAVY -> 1.05
    }

    /** Total insulation of an outfit: the sum of [clo] over its items' warmth levels. */
    fun outfitClo(items: List<EngineItem>): Double = items.sumOf { clo(it.warmthLevel) }

    /**
     * Insulation needed for a day with the given low: `max(0, 0.04 * (18 - effective))`, where
     * `effective` is the low minus [WIND_CHILL_C] when windy. That is 0 at 18 C and above, 0.32
     * at 10 C, 0.72 at 0 C and 1.12 at -10 C: a sweater suffices at 10 C, a coat at 0 C, and a
     * coat plus a sweater at -10 C. As a cross-check, Schiavon and Lee (2013, the ASHRAE 55
     * clothing model) has a cold-side slope of about 0.036 clo per C, measured indoors; it
     * checks the shape and is not the source.
     */
    fun need(lowC: Double, windy: Boolean): Double =
        maxOf(0.0, 0.04 * (18.0 - effectiveLowC(lowC, windy)))

    /** The low as it feels: [lowC] minus [WIND_CHILL_C] when windy. */
    fun effectiveLowC(lowC: Double, windy: Boolean): Double = lowC - if (windy) WIND_CHILL_C else 0.0

    /**
     * The need for a day with [weather]: [need] at its low (falling back to the high), windy when
     * [EngineWeather.isWindy]; null when there is no weather or neither temperature is known.
     */
    fun need(weather: EngineWeather?): Double? {
        val lowC = weather?.dayLowC() ?: return null
        return need(lowC, weather.isWindy)
    }

    /**
     * Insulation in whole hundredths of a clo. Every comparison of insulation against the need
     * (the planner's owned bound, assembly's feasibility window) is made in this unit, so the two
     * always agree; clo levels are discrete, so it is exact for items.
     */
    fun centiClo(level: WarmthLevel): Int = (clo(level) * 100).roundToInt()

    /** The least insulation (centi-clo) that meets [need]; sums of decimal clo values are inexact. */
    fun needCentiClo(need: Double): Int = ceil(need * 100 - CLO_EPSILON).toInt()

    /** The most insulation (centi-clo) that is not too warm for [need]: need + [NOT_TOO_WARM_MARGIN_CLO]. */
    fun maxCentiClo(need: Double): Int = floor((need + NOT_TOO_WARM_MARGIN_CLO) * 100 + CLO_EPSILON).toInt()

    /** True when [centiClo] of insulation meets [need] (clo), compared in centi-clo ([needCentiClo]). */
    fun reachesNeed(centiClo: Int, need: Double): Boolean = centiClo >= needCentiClo(need)

    /** Tolerance for clo values against the need before rounding to centi-clo. */
    private const val CLO_EPSILON = 1e-6

    /** Spare insulation (clo) over the need before an outfit counts as too warm. */
    const val NOT_TOO_WARM_MARGIN_CLO = 0.45

    /**
     * WARMTH is a requirement only when the day's high is below this (C). Owner decision: a cool
     * morning with a hot afternoon shouldn't force a layer, so on such a day the warmth fit only
     * ranks a layer higher. Tunable.
     */
    const val WARMTH_REQUIRED_BELOW_HIGH_C = 24.0

    /** Heavy items are excluded when the unadjusted high is at least this (C). */
    const val HEAVY_EXCLUDED_FROM_C = 22.0

    /**
     * Open footwear (see [Slots.isOpenFootwear]) is never usable when the day's low is below this
     * (C). Owner decision (spec resolution 12): sandals and slippers on a cold day are a poor
     * suggestion whatever else the wardrobe offers.
     */
    const val OPEN_FOOTWEAR_EXCLUDED_BELOW_LOW_C = 10.0

    /** Rain matters only when the effective low is below this (C). */
    const val RAIN_BELOW_LOW_C = 20.0

    /** Wind lowers the effective temperature by this much (C). */
    const val WIND_CHILL_C = 3.0
}

/** Seeded subcategory names that fill the outfit's warmth slots. */
object Slots {
    val MID_LAYER_SUBCATEGORIES = setOf("Sweater", "Cardigan", "Hoodie", "Sweatshirt")
    val BASE_TOP_SUBCATEGORIES = setOf("T-Shirt", "Shirt", "Polo", "Blouse", "Tank Top", "Bodysuit")
    val WARMTH_ACCESSORY_SUBCATEGORIES = setOf("Scarf", "Hat/Cap")
    val OPEN_FOOTWEAR_SUBCATEGORIES = setOf("Sandals", "Slippers")

    fun isMidLayer(item: EngineItem): Boolean =
        item.outfitRole == "Top" && item.subcategoryName in MID_LAYER_SUBCATEGORIES

    fun isBaseTop(item: EngineItem): Boolean =
        item.outfitRole == "Top" && item.subcategoryName in BASE_TOP_SUBCATEGORIES

    fun isOpenFootwear(item: EngineItem): Boolean =
        item.outfitRole == "Footwear" && item.subcategoryName in OPEN_FOOTWEAR_SUBCATEGORIES

    fun isWarmthAccessory(item: EngineItem): Boolean =
        item.outfitRole == "Accessory" && item.subcategoryName in WARMTH_ACCESSORY_SUBCATEGORIES
}

/**
 * The day's requirements, triggered by what the user owns (clean or dirty), not by what is clean
 * today. Warmth, rain and not-too-warm follow the day's low, but WARMTH is a requirement only when
 * the high is below [Warmth.WARMTH_REQUIRED_BELOW_HIGH_C]. "Windy" reuses
 * [EngineWeather.isWindy].
 */
fun planDay(input: EngineInput): DayPlan {
    val weather = input.weather
    val lowC = weather?.dayLowC()
    val highC = weather?.let { it.tempHighC ?: it.tempLowC }
    val owned = input.candidates
    val active = mutableSetOf<Requirement>()

    if (input.occasion != null) active += Requirement.OCCASION
    if (owned.any { it.outfitRole == "Footwear" } && input.occasion?.name != "Loungewear") {
        active += Requirement.FOOTWEAR
    }

    val need = Warmth.need(weather)
    if (weather != null && lowC != null) {
        active += Requirement.NOT_TOO_WARM
        val coolAfternoon = highC == null || highC < Warmth.WARMTH_REQUIRED_BELOW_HIGH_C
        if (need != null && need > 0.0 && coolAfternoon && Warmth.reachesNeed(ownedWarmthBound(owned, lowC), need)) {
            active += Requirement.WARMTH
        }
        if (weather.isRaining && Warmth.effectiveLowC(lowC, weather.isWindy) < Warmth.RAIN_BELOW_LOW_C &&
            owned.any { it.rainReady && (it.outfitRole == "Outerwear" || it.outfitRole == "Footwear") }
        ) {
            active += Requirement.RAIN
        }
    }
    return DayPlan(active, input.occasion, need, lowC, highC)
}

/** The day's low, falling back to the high; null when neither is known. */
private fun EngineWeather.dayLowC(): Double? = tempLowC ?: tempHighC

/**
 * The most insulation (centi-clo, [Warmth.centiClo]) an outfit of owned items can reach, built by
 * the same core and slot rules as assembly: the better of the best Top + Bottom core (the warmest
 * top, or the warmest base top under the warmest mid-layer when a base top is owned, plus the
 * warmest bottom) and the warmest OnePiece, plus the warmest outerwear, shoes, warmth accessory and
 * other accessory (the day needs warmth whenever this is asked, so a scarf or hat fills only the
 * warmth accessory slot). A role nobody owns adds nothing, and a Top + Bottom core needs both.
 *
 * Owned means clean or dirty (spec resolution 2). Only the filters that hold whatever is kept apply:
 * no open shoes when the low is below [Warmth.OPEN_FOOTWEAR_EXCLUDED_BELOW_LOW_C]. Heavy items
 * count, since they are excluded only while NOT_TOO_WARM is kept.
 */
internal fun ownedWarmthBound(owned: List<EngineItem>, lowC: Double?): Int {
    val coldLow = lowC != null && lowC < Warmth.OPEN_FOOTWEAR_EXCLUDED_BELOW_LOW_C
    val usable = owned.filterNot { coldLow && Slots.isOpenFootwear(it) }
    fun best(pick: (EngineItem) -> Boolean): Int? =
        usable.filter(pick).maxOfOrNull { Warmth.centiClo(it.warmthLevel) }

    val anyTop = best { it.outfitRole == "Top" }
    val baseTop = best(Slots::isBaseTop)
    val midLayer = best(Slots::isMidLayer)
    val layeredTop = if (baseTop != null) baseTop + (midLayer ?: 0) else null
    val top = listOfNotNull(anyTop, layeredTop).maxOrNull()
    val bottom = best { it.outfitRole == "Bottom" }
    val pairCore = if (top != null && bottom != null) top + bottom else null
    val core = listOfNotNull(pairCore, best { it.outfitRole == "OnePiece" }).maxOrNull() ?: return 0

    return core +
        (best { it.outfitRole == "Outerwear" } ?: 0) +
        (best { it.outfitRole == "Footwear" } ?: 0) +
        (best(Slots::isWarmthAccessory) ?: 0) +
        (best { it.outfitRole == "Accessory" && !Slots.isWarmthAccessory(it) } ?: 0)
}
