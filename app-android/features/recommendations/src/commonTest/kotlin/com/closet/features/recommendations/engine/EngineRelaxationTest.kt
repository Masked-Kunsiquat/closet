package com.closet.features.recommendations.engine

import com.closet.core.data.weather.WarmthLevel
import com.closet.features.recommendations.engine.Requirement.OCCASION
import com.closet.features.recommendations.engine.Requirement.RAIN
import com.closet.features.recommendations.engine.Requirement.WARMTH
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two-stage engine (#147): the relaxation ladder keeps requirements greedily in priority order. */
class EngineRelaxationTest {

    private val engine = OutfitRecommendationEngine()

    private fun top(id: Long, sub: String, level: WarmthLevel = WarmthLevel.NONE, occasions: Set<Long> = emptySet()) =
        item(id, "Top", subcategoryName = sub, warmthLevel = level, occasionIds = occasions)

    private fun List<OutfitCombo>.ids() = map { it.key() }

    @Test
    fun `nothing is relaxed when the page can be filled`() {
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "Shirt"), top(3, "Polo"),
                item(4, "Bottom", subcategoryName = "Jeans"),
                item(5, "Footwear", subcategoryName = "Sneakers"),
            ),
            weather = weather(tempLow = 22.0, tempHigh = 26.0),
        )
        val result = engine.recommendDetailed(input)
        assertEquals(3, result.combos.size)
        assertEquals(emptySet<Requirement>(), result.relaxed)
    }

    @Test
    fun `only occasion is relaxed when only occasion blocks`() {
        // 2 C in the rain: need 0.64 clo. Every core is tagged for another occasion than Work.
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt", occasions = setOf(2L)),
                top(2, "Shirt", occasions = setOf(2L)),
                top(3, "Polo", occasions = setOf(2L)),
                item(4, "Bottom", subcategoryName = "Jeans", occasionIds = setOf(2L)),
                item(5, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.WARM),
                item(6, "Footwear", subcategoryName = "Rain Boots", rainReady = true),
            ),
            weather = weather(tempLow = 2.0, tempHigh = 6.0, isRaining = true),
            occasion = EngineOccasion(1, "Work"),
        )
        val need = planDay(input).warmthNeedClo!!
        val result = engine.recommendDetailed(input)
        assertEquals(setOf(OCCASION), result.relaxed)
        assertTrue(result.combos.isNotEmpty())
        result.combos.forEach { r ->
            assertTrue(r.items.any { it.outfitRole == "Footwear" }, "no shoes: ${r.key()}")
            assertTrue(r.items.any { it.rainReady }, "no rain gear: ${r.key()}")
            assertTrue(Warmth.outfitClo(r.items) >= need - 1e-9, "below $need: ${r.key()}")
        }
    }

    @Test
    fun `rain is relaxed before warmth`() {
        // 2 C in the rain: need 0.64 clo. Only the warm coat reaches it, and the only rain gear is a
        // light raincoat in the same slot, with no mid-layer to add.
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "Shirt"), top(3, "Polo"),
                item(4, "Bottom", subcategoryName = "Jeans"),
                item(5, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.WARM),
                item(6, "Outerwear", subcategoryName = "Raincoat", warmthLevel = WarmthLevel.LIGHT, rainReady = true),
                item(7, "Footwear", subcategoryName = "Sneakers"),
            ),
            weather = weather(tempLow = 2.0, tempHigh = 6.0, isRaining = true),
        )
        val need = planDay(input).warmthNeedClo!!
        val result = engine.recommendDetailed(input)
        assertEquals(setOf(RAIN), result.relaxed)
        assertTrue(result.combos.isNotEmpty())
        result.combos.forEach { r ->
            assertTrue(Warmth.outfitClo(r.items) >= need - 1e-9, "below $need: ${r.key()}")
        }
    }

    @Test
    fun `cold rain with only tops and bottoms still returns a page`() {
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "Shirt"),
                item(3, "Bottom", subcategoryName = "Jeans"),
            ),
            weather = weather(tempLow = 2.0, tempHigh = 6.0, isRaining = true),
        )
        val result = engine.recommendDetailed(input)
        assertTrue(result.combos.isNotEmpty())
        assertTrue(planDay(input).active.containsAll(result.relaxed), "relaxed ${result.relaxed}")
    }

    @Test
    fun `a relaxed warmth still prefers the warmest available`() {
        // -10 C: need 1.12 clo. A dirty heavy coat makes warmth active, but only the sweater is clean.
        val input = engineInput(
            candidates = listOf(
                top(1, "Sweater", WarmthLevel.MEDIUM),
                top(2, "T-Shirt"),
                item(3, "Bottom", subcategoryName = "Jeans"),
                item(4, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.HEAVY, isClean = false),
            ),
            weather = weather(tempLow = -10.0, tempHigh = -5.0),
        )
        val result = engine.recommendDetailed(input)
        assertTrue(WARMTH in result.relaxed, "relaxed ${result.relaxed}")
        assertTrue(result.combos.first().items.any { it.id == 1L }, "first: ${result.combos.ids()}")
    }

    @Test
    fun `exclusion never changes the kept requirements`() {
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "Shirt"), top(3, "Polo"), top(4, "Blouse"),
                top(5, "Sweater", WarmthLevel.MEDIUM),
                item(6, "Bottom", subcategoryName = "Jeans"),
                item(7, "Bottom", subcategoryName = "Trousers"),
                item(8, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.WARM),
                item(9, "Outerwear", subcategoryName = "Raincoat", warmthLevel = WarmthLevel.LIGHT, rainReady = true),
                item(10, "Footwear", subcategoryName = "Sneakers"),
            ),
            weather = weather(tempLow = 2.0, tempHigh = 6.0, isRaining = true),
        )
        val plan = planDay(input)
        val first = engine.recommendDetailed(input)
        val second = engine.recommendDetailed(input, exclude = first.combos.map { it.key() }.toSet())
        assertEquals(first.relaxed, second.relaxed)
        val kept = plan.active - second.relaxed
        second.combos.forEach { assertTrue(engine.meetsAll(it.items, plan, kept), "${it.key()} breaks $kept") }
    }

    @Test
    fun `dirty rain gear relaxes rain without the wash switch`() {
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "Shirt"), top(3, "Polo"),
                item(4, "Bottom", subcategoryName = "Jeans"),
                item(5, "Outerwear", subcategoryName = "Raincoat", warmthLevel = WarmthLevel.LIGHT, rainReady = true, isClean = false),
                item(6, "Outerwear", subcategoryName = "Jacket", warmthLevel = WarmthLevel.LIGHT),
            ),
            weather = weather(tempLow = 12.0, tempHigh = 15.0, isRaining = true),
        )
        val result = engine.recommendDetailed(input)
        assertTrue(RAIN in result.relaxed, "relaxed ${result.relaxed}")
        assertTrue(result.combos.isNotEmpty())
        result.combos.forEach { r -> assertTrue(r.items.none { it.id == 5L }, "the dirty raincoat: ${r.key()}") }
    }
}
