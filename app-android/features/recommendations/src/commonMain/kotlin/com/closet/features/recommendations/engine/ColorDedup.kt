package com.closet.features.recommendations.engine

/**
 * The key [OutfitRecommendationEngine]'s near-duplicate trimming groups candidates by. Two items
 * of one role with the same key are near-identical. (Training no longer uses it: the historical
 * strata stopped de-duplicating in #135.)
 *
 * The colour part, in order:
 * 1. [EngineItem.colorHexes] non-empty: the sorted, distinct set of each tag's colour-name hex
 *    (`fallbackHex ?: hex`, trimmed and upper-cased). The data layer sets `fallbackHex` to the named
 *    colour's hex, so this identifies colour names and ignores measured shades: Navy and Royal Blue
 *    stay apart, two Navy items with different measured hexes collapse.
 * 2. No hexes but [EngineItem.colorFamilies] non-empty: the sorted families.
 * 3. Neither: unique to the item, so it never collapses.
 *
 * The subcategory is always part of the key, and so are the effective [EngineItem.warmthLevel] and
 * [EngineItem.rainReady]: items that look alike but differ in warmth or rain-readiness are not
 * near-identical for the day's requirements, so each keeps a representative (otherwise a rain-ready
 * boot sorted behind its plain twin could be the only rain gear and be dropped).
 */
internal fun EngineItem.colorDedupKey(): String {
    val color = when {
        colorHexes.isNotEmpty() ->
            "h:" + colorHexes.map { (it.fallbackHex ?: it.hex).trim().uppercase() }.distinct().sorted().joinToString(",")
        colorFamilies.isNotEmpty() -> "f:" + colorFamilies.sorted().joinToString(",")
        else -> return "no-color-$id"
    }
    return "$color::$subcategoryId::$warmthLevel::$rainReady"
}
