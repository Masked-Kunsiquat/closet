package com.closet.features.recommendations.engine

import com.closet.core.data.weather.WarmthLevel
import com.closet.features.recommendations.engine.OutfitRecommendationEngine.Companion.BEAM_PER_CORE
import com.closet.features.recommendations.engine.OutfitRecommendationEngine.Companion.CORE_BEAM
import com.closet.features.recommendations.engine.OutfitRecommendationEngine.Companion.TOP_N
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two-stage engine (#147): `feasiblePageSize` is a shortcut for the size of a default [TOP_N]
 * page, so it must equal `assemble(...).size` for every set of kept requirements.
 */
class FeasiblePageSizeTest {

    private val engine = OutfitRecommendationEngine()

    private fun Set<Requirement>.subsets(): List<Set<Requirement>> =
        fold(listOf(emptySet())) { acc, requirement -> acc + acc.map { it + requirement } }

    /** Asserts the equivalence over every subset of the day's active requirements; returns the sizes. */
    private fun assertEquivalent(name: String, input: EngineInput): List<Int> {
        val plan = planDay(input)
        return plan.active.subsets().map { kept ->
            val expected = engine.assemble(input, TOP_N, emptySet(), null, CORE_BEAM, BEAM_PER_CORE, plan, kept).size
            assertEquals(expected, engine.feasiblePageSize(input, plan, kept), "$name with $kept kept")
            expected
        }
    }

    private val work = EngineOccasion(1, "Work")

    /** Many cores (the shortcut path): base tops, mid-layers, bottoms, a OnePiece, rain gear, a scarf. */
    private val fullWardrobe = listOf(
        item(1, "Top", subcategoryName = "T-Shirt", warmthLevel = WarmthLevel.LIGHT, occasionIds = setOf(1L)),
        item(2, "Top", subcategoryName = "Shirt", warmthLevel = WarmthLevel.LIGHT, occasionIds = setOf(2L)),
        item(3, "Top", subcategoryName = "Polo", warmthLevel = WarmthLevel.LIGHT),
        item(4, "Top", subcategoryName = "Sweater", warmthLevel = WarmthLevel.WARM, occasionIds = setOf(1L)),
        item(5, "Top", subcategoryName = "Hoodie", warmthLevel = WarmthLevel.MEDIUM, occasionIds = setOf(2L)),
        item(10, "Bottom", subcategoryName = "Jeans", warmthLevel = WarmthLevel.MEDIUM, occasionIds = setOf(1L)),
        item(11, "Bottom", subcategoryName = "Shorts", warmthLevel = WarmthLevel.NONE, occasionIds = setOf(2L)),
        item(12, "OnePiece", subcategoryName = "Dress", warmthLevel = WarmthLevel.LIGHT, occasionIds = setOf(2L)),
        item(20, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.HEAVY),
        item(21, "Outerwear", subcategoryName = "Raincoat", warmthLevel = WarmthLevel.LIGHT, rainReady = true),
        item(30, "Footwear", subcategoryName = "Sneakers"),
        item(31, "Footwear", subcategoryName = "Rain Boots", rainReady = true),
        item(40, "Accessory", subcategoryName = "Scarf", warmthLevel = WarmthLevel.MEDIUM),
    )

    /** Few cores (the fallback path): one base top, a mid-layer, one bottom, a OnePiece. */
    private val smallWardrobe = listOf(
        item(1, "Top", subcategoryName = "T-Shirt", warmthLevel = WarmthLevel.LIGHT, occasionIds = setOf(2L)),
        item(4, "Top", subcategoryName = "Cardigan", warmthLevel = WarmthLevel.HEAVY),
        item(10, "Bottom", subcategoryName = "Jeans", warmthLevel = WarmthLevel.MEDIUM, occasionIds = setOf(1L)),
        item(12, "OnePiece", subcategoryName = "Dress", warmthLevel = WarmthLevel.LIGHT, occasionIds = setOf(2L)),
        item(20, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.HEAVY),
        item(21, "Outerwear", subcategoryName = "Raincoat", warmthLevel = WarmthLevel.LIGHT, rainReady = true),
        item(30, "Footwear", subcategoryName = "Rain Boots", rainReady = true),
    )

    private fun withoutFootwear(items: List<EngineItem>) = items.filter { it.outfitRole != "Footwear" }

    private val coldRain = weather(tempLow = 2.0, tempHigh = 6.0, isRaining = true, isWindy = true)
    private val mildRain = weather(tempLow = 12.0, tempHigh = 16.0, isRaining = true)
    private val hot = weather(tempLow = 24.0, tempHigh = 31.0)

    @Test
    fun `the shortcut equals assemble on a full wardrobe`() {
        val sizes = listOf(
            assertEquivalent("cold rain at work", engineInput(fullWardrobe, weather = coldRain, occasion = work)),
            assertEquivalent("cold rain", engineInput(fullWardrobe, weather = coldRain)),
            assertEquivalent("mild rain without shoes", engineInput(withoutFootwear(fullWardrobe), weather = mildRain)),
            assertEquivalent("hot at work", engineInput(fullWardrobe, weather = hot, occasion = work)),
            assertEquivalent("no weather", engineInput(fullWardrobe)),
        ).flatten()
        assertTrue(TOP_N in sizes, "no subset filled the page: $sizes")
    }

    @Test
    fun `the shortcut equals assemble on a small wardrobe`() {
        val sizes = listOf(
            assertEquivalent("cold rain at work", engineInput(smallWardrobe, weather = coldRain, occasion = work)),
            assertEquivalent("cold rain without shoes", engineInput(withoutFootwear(smallWardrobe), weather = coldRain)),
            assertEquivalent("mild rain", engineInput(smallWardrobe, weather = mildRain, occasion = work)),
            assertEquivalent("hot", engineInput(smallWardrobe, weather = hot)),
        ).flatten()
        // The fallback path runs whenever fewer than TOP_N cores are feasible; some pages come up short.
        assertTrue(sizes.any { it < TOP_N }, "every page filled: $sizes")
    }
}
