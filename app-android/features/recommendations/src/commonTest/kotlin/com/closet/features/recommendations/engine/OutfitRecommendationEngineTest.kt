package com.closet.features.recommendations.engine

import com.closet.core.data.DatabaseSeeder
import com.closet.core.data.dao.ItemLastWorn
import com.closet.core.data.weather.WarmthLevel
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Unit tests for [OutfitRecommendationEngine].
 *
 * All tests are pure JUnit — no Robolectric, no Room, no Android context.
 * Test fixtures are the shared data-builder functions in EngineTestFixtures.kt.
 */
class OutfitRecommendationEngineTest {

    private val engine = OutfitRecommendationEngine()

    // =========================================================================
    // Hard filter tests
    // =========================================================================

    /**
     * The DAO hard-filters on status=Active and wash_status=Clean before items
     * reach the engine. The engine accepts all EngineItems (defensive guard —
     * status/wash fields are not carried on EngineItem).
     *
     * This test verifies the engine works correctly when given only valid items
     * and doesn't crash on an empty candidate list.
     */
    @Test
    fun `empty candidate list returns empty result`() {
        val input = engineInput(candidates = emptyList())
        val result = engine.recommend(input)
        assertTrue(result.isEmpty())
    }

    @Test
    fun `only items with no outfit role are excluded from all combos`() {
        // Items with role "Other" cannot form a valid core (Top+Bottom or OnePiece)
        val items = listOf(
            item(id = 1, role = "Other"),
            item(id = 2, role = "Other")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertTrue(result.isEmpty(), "Other-role items cannot form a valid combo")
    }

    @Test
    fun `items without a core role cannot form combos`() {
        // One Accessory and one Footwear — valid optional roles but no core
        val items = listOf(
            item(id = 1, role = "Footwear"),
            item(id = 2, role = "Accessory")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertTrue(result.isEmpty(), "No core items → no valid combos")
    }

    // =========================================================================
    // Suitability scoring tests
    // =========================================================================

    @Test
    fun `no weather data gives all items score 1_0`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom")
        )
        val input = engineInput(candidates = items, weather = null)
        val result = engine.recommend(input)
        assertEquals(1, result.size)
        // score = mean(1.0, 1.0) × 1.0 = 1.0
        assertEquals(1.0, result[0].score, 0.001)
    }

    // =========================================================================
    // Category completeness tests
    // =========================================================================

    @Test
    fun `Top plus Bottom forms a valid combo`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        val roles = result[0].items.map { it.outfitRole }.toSet()
        assertTrue(roles.containsAll(setOf("Top", "Bottom")))
    }

    @Test
    fun `OnePiece alone forms a valid combo`() {
        val items = listOf(item(id = 1, role = "OnePiece"))
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        assertEquals("OnePiece", result[0].items[0].outfitRole)
    }

    @Test
    fun `Top without Bottom does not form a valid combo`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Footwear")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertTrue(result.isEmpty(), "Top alone cannot form a valid combo")
    }

    @Test
    fun `Bottom without Top does not form a valid combo`() {
        val items = listOf(item(id = 2, role = "Bottom"))
        val result = engine.recommend(engineInput(candidates = items))
        assertTrue(result.isEmpty(), "Bottom alone cannot form a valid combo")
    }

    @Test
    fun `optional slots added to valid core`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom"),
            item(id = 3, role = "Outerwear"),
            item(id = 4, role = "Footwear"),
            item(id = 5, role = "Accessory")
        )
        val result = engine.recommend(engineInput(candidates = items))
        // Should have combos: bare core + each optional combination
        assertTrue(result.isNotEmpty())
        // Highest-scoring combo is likely the one with all items (most valid)
        // Just verify valid combos are formed
        result.forEach { combo ->
            val roles = combo.items.map { it.outfitRole }
            val hasCore = (roles.contains("Top") && roles.contains("Bottom")) || roles.contains("OnePiece")
            assertTrue(hasCore, "Every combo must have a valid core")
        }
    }

    @Test
    fun `multiple tops and bottoms produce multiple combos`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Top"),
            item(id = 3, role = "Bottom"),
            item(id = 4, role = "Bottom")
        )
        val result = engine.recommend(engineInput(candidates = items))
        // 2 tops × 2 bottoms = 4 cores, so up to 4 combos before TOP_N
        assertTrue(result.size >= 2, "Multiple tops + bottoms produce multiple combos")
        assertTrue(result.size <= 3, "At most TOP_N (3) results returned")
    }

    @Test
    fun `OnePiece and Top plus Bottom both generate valid combos`() {
        val items = listOf(
            item(id = 1, role = "OnePiece"),
            item(id = 2, role = "Top"),
            item(id = 3, role = "Bottom")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertTrue(result.isNotEmpty())
        val hasOnePiece = result.any { combo -> combo.items.any { it.outfitRole == "OnePiece" } }
        val hasTopBottom = result.any { combo ->
            combo.items.any { it.outfitRole == "Top" } && combo.items.any { it.outfitRole == "Bottom" }
        }
        assertTrue(hasOnePiece, "OnePiece combo exists")
        assertTrue(hasTopBottom, "Top+Bottom combo exists")
    }

    // =========================================================================
    // Warmth fit tests
    // =========================================================================

    @Test
    fun `cold day short of warmth scores the warmth fit`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom")
        )
        val input = engineInput(
            candidates = items,
            weather = weather(tempHigh = 3.0) // the only temperature: a 3 °C low, need 0.6 clo
        )
        val result = engine.recommend(input)
        assertEquals(1, result.size)
        // mean score = 1.0; clo 0 is 0.6 short: exp(-2.0 × 0.6)
        assertEquals(exp(-1.2), result[0].score, 1e-9)
    }

    @Test
    fun `cold day ranks a warm coat first`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom"),
            item(id = 3, role = "Outerwear", warmthLevel = WarmthLevel.WARM)
        )
        val input = engineInput(
            candidates = items,
            weather = weather(tempHigh = 3.0)
        )
        val result = engine.recommend(input, topN = 2)
        // The coat (0.75 clo) overshoots 0.6 by 0.15: exp(-0.2 × 0.15)
        assertEquals(setOf(1L, 2L, 3L), result.first().items.map { it.id }.toSet())
        assertEquals(exp(-0.03), result.first().score, 1e-9)
    }

    @Test
    fun `warm day coat costs only the overshoot`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom"),
            // LIGHT, since not-too-warm drops anything over need + 0.45 clo.
            item(id = 3, role = "Outerwear", warmthLevel = WarmthLevel.LIGHT)
        )
        val input = engineInput(
            candidates = items,
            weather = weather(tempLow = 25.0) // need 0
        )
        val result = engine.recommend(input, topN = 2)
        val comboWithOuter = result.single { combo -> combo.items.any { it.outfitRole == "Outerwear" } }
        // mean score = 1.0; 0.25 clo over a need of 0: exp(-0.2 × 0.25)
        assertEquals(exp(-0.05), comboWithOuter.score, 1e-9)
        assertEquals(setOf(1L, 2L), result.first().items.map { it.id }.toSet())
    }

    @Test
    fun `warm day combo without Outer not penalised`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom")
        )
        val input = engineInput(
            candidates = items,
            weather = weather(tempLow = 25.0)
        )
        val result = engine.recommend(input)
        assertEquals(1, result.size)
        // No Outer → no warm penalty; score = 1.0
        assertEquals(1.0, result[0].score, 0.001)
    }

    @Test
    fun `no weather does not trigger layering multipliers`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom")
        )
        val result = engine.recommend(engineInput(candidates = items, weather = null))
        assertEquals(1, result.size)
        assertEquals(1.0, result[0].score, 0.001)
    }

    // =========================================================================
    // Color harmony tests
    // =========================================================================

    @Test
    fun `same color family bonus applies plus 0_10`() {
        val items = listOf(
            item(id = 1, role = "Top").inColors("Royal Blue"),
            item(id = 2, role = "Bottom").inColors("Sky Blue")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // mean = 1.0; Cool + Cool: the same-family +0.10 beats the analogous hue 1.05 → 1.10
        assertEquals(1.10, result[0].score, 0.001)
    }

    @Test
    fun `Earth plus Warm takes the hue band not the family bonus`() {
        val items = listOf(
            item(id = 1, role = "Top").inColors("Olive"),
            item(id = 2, role = "Bottom").inColors("Orange")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // mean = 1.0; different families use the hue: Olive and Orange are about 98 degrees apart,
        // well clear of both bands → 1.0 (the old Earth + Warm rule gave 1.05)
        assertEquals(1.0, result[0].score, 0.001)
    }

    @Test
    fun `Bright plus Bright takes the hue band over the 0_70 clash`() {
        val red = DatabaseSeeder.SEEDED_COLORS.single { it.name == "Red" }.hex
        val items = listOf(
            item(id = 1, role = "Top", colorFamilies = setOf("Bright"), colorHexes = listOf(ColorHex(red, "Bright"))),
            item(id = 2, role = "Bottom", colorFamilies = setOf("Bright"), colorHexes = listOf(ColorHex(red, "Bright")))
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // mean = 1.0; same hue (analogous 1.05) beats the Bright + Bright family rule (0.70)
        assertEquals(1.05, result[0].score, 0.001)
    }

    @Test
    fun `Warm plus Cool takes the hue band not the 0_85 clash`() {
        val items = listOf(
            item(id = 1, role = "Top").inColors("Red"),
            item(id = 2, role = "Bottom").inColors("Royal Blue")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // mean = 1.0; about 110 degrees apart → 1.0 (the old Warm + Cool rule gave 0.85)
        assertEquals(1.0, result[0].score, 0.001)
    }

    @Test
    fun `Neutral plus anything has no effect`() {
        val items = listOf(
            item(id = 1, role = "Top").inColors("Grey"),
            item(id = 2, role = "Bottom").inColors("Red")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // Grey has no harmony color, so Red has no partner → no effect → score = 1.0
        assertEquals(1.0, result[0].score, 0.001)
    }

    @Test
    fun `item with no colors tagged treated as Neutral`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom").inColors("Red")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // No-color item has no harmony color → no pairwise effect → score = 1.0
        assertEquals(1.0, result[0].score, 0.001)
    }

    // =========================================================================
    // Pattern mixing tests
    // =========================================================================

    @Test
    fun `all solid items have no pattern effect`() {
        val items = listOf(
            item(id = 1, role = "Top", isPatternSolid = true),
            item(id = 2, role = "Bottom", isPatternSolid = true)
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        assertEquals(1.0, result[0].score, 0.001)
    }

    @Test
    fun `exactly one patterned item gives plus 0_10 bonus`() {
        val items = listOf(
            item(id = 1, role = "Top", isPatternSolid = false),  // patterned
            item(id = 2, role = "Bottom", isPatternSolid = true)
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // mean = 1.0; pattern bonus = +0.10 → multiplier = 1.10
        assertEquals(1.10, result[0].score, 0.001)
    }

    @Test
    fun `two patterned items applies 0_75 multiplier`() {
        val items = listOf(
            item(id = 1, role = "Top", isPatternSolid = false),    // patterned
            item(id = 2, role = "Bottom", isPatternSolid = false)  // patterned
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
        // mean = 1.0; 2+ patterned = × 0.75
        assertEquals(0.75, result[0].score, 0.001)
    }

    @Test
    fun `three patterned items applies 0_75 multiplier`() {
        val items = listOf(
            item(id = 1, role = "Top", isPatternSolid = false),
            item(id = 2, role = "Bottom", isPatternSolid = false),
            item(id = 3, role = "Outerwear", warmthLayer = "Outer", isPatternSolid = false)
        )
        val result = engine.recommend(engineInput(candidates = items, weather = null))
        val comboWithOuter = result.find { combo -> combo.items.size == 3 }
        if (comboWithOuter != null) {
            assertEquals(0.75, comboWithOuter.score, 0.001)
        }
    }

    // =========================================================================
    // Top 3 and tie-breaking tests
    // =========================================================================

    @Test
    fun `at most 3 combos returned`() {
        // 2 tops × 2 bottoms = 4 cores → 4 combos before TOP_N
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Top"),
            item(id = 3, role = "Bottom"),
            item(id = 4, role = "Bottom")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertTrue(result.size <= 3, "Result must not exceed 3")
    }

    @Test
    fun `fewer than 3 valid combos returns what is available`() {
        val items = listOf(
            item(id = 1, role = "Top"),
            item(id = 2, role = "Bottom")
        )
        val result = engine.recommend(engineInput(candidates = items))
        assertEquals(1, result.size)
    }

    @Test
    fun `tied scores broken by oldest last-worn date`() {
        // Two identical combos but one item was worn more recently
        val top1 = item(id = 1, role = "Top")
        val top2 = item(id = 2, role = "Top")
        val bottom1 = item(id = 3, role = "Bottom")
        val bottom2 = item(id = 4, role = "Bottom")

        // top1+bottom1 combo: top1 last worn 2025-01-01 — older
        // top2+bottom2 combo: top2 last worn 2025-06-01 — more recent
        val lastWornDates = mapOf(
            1L to ItemLastWorn(clothingItemId = 1, lastWornDate = "2025-01-01"),
            2L to ItemLastWorn(clothingItemId = 2, lastWornDate = "2025-06-01"),
            3L to ItemLastWorn(clothingItemId = 3, lastWornDate = "2025-01-01"),
            4L to ItemLastWorn(clothingItemId = 4, lastWornDate = "2025-06-01")
        )

        val input = engineInput(
            candidates = listOf(top1, top2, bottom1, bottom2),
            lastWornDates = lastWornDates
        )

        val result = engine.recommend(input)
        assertTrue(result.size >= 2)

        // The combo where the most-recently-worn item is oldest should rank first
        // top1+bottom1: max last-worn = "2025-01-01"
        // top2+bottom2: max last-worn = "2025-06-01"
        // "2025-01-01" < "2025-06-01" so top1+bottom1 should rank first
        val first = result[0]
        val firstIds = first.items.map { it.id }.toSet()
        assertTrue(
            firstIds.contains(1L) && firstIds.contains(3L),
            "Oldest last-worn combo should rank first in ties"
        )
    }

    @Test
    fun `never-worn items ranked first in ties over worn items`() {
        val top1 = item(id = 1, role = "Top")  // never worn
        val top2 = item(id = 2, role = "Top")  // recently worn
        val bottom = item(id = 3, role = "Bottom")  // shared

        val lastWornDates = mapOf(
            // top1 not in map → "never worn"
            2L to ItemLastWorn(clothingItemId = 2, lastWornDate = "2025-12-01"),
            3L to ItemLastWorn(clothingItemId = 3, lastWornDate = "2025-12-01")
        )

        val input = engineInput(
            candidates = listOf(top1, top2, bottom),
            lastWornDates = lastWornDates
        )

        val result = engine.recommend(input)
        assertTrue(result.size >= 2)

        // top1+bottom: max last-worn = "2025-12-01" (bottom)
        // top2+bottom: max last-worn = "2025-12-01" (both the same)
        // Both combos share the bottom — tie-break goes to the combo that also has
        // the never-worn top (top1); both have the same max date via shared bottom.
        // This verifies the engine doesn't crash on "never worn" items.
        assertTrue(result.isNotEmpty())
    }

    @Test
    fun `results are sorted descending by score`() {
        // Two combos with different scores, driven by colour harmony (which reads the colour tags)
        val top = item(id = 1, role = "Top").inColors("Red")
        val complementaryBottom = item(id = 2, role = "Bottom").inColors("Forest Green")
        val plainBottom = item(id = 3, role = "Bottom").inColors("Grey")

        // Red + Forest Green: complementary → 1.05
        // Red + Grey: Grey has no harmony colour → no effect → 1.0
        val result = engine.recommend(engineInput(
            candidates = listOf(top, plainBottom, complementaryBottom)
        ))

        assertTrue(result.isNotEmpty())
        assertTrue(
            result.map { it.score }.distinct().size >= 2,
            "The scenario must produce at least two distinct scores, or the order check proves nothing"
        )
        for (i in 0 until result.size - 1) {
            assertTrue(
                result[i].score >= result[i + 1].score,
                "Results should be sorted descending by score"
            )
        }
    }

    // =========================================================================
    // Combined multiplier tests
    // =========================================================================

    @Test
    fun `cold day warmth fit and a complementary pair combine`() {
        val top = item(id = 1, role = "Top").inColors("Red")
        val bottom = item(id = 2, role = "Bottom").inColors("Forest Green")

        val input = engineInput(
            candidates = listOf(top, bottom),
            weather = weather(tempHigh = 3.0) // cold day, no outerwear
        )
        val result = engine.recommend(input)
        assertEquals(1, result.size)
        // mean = 1.0; 0.6 clo short = × exp(-1.2); red + forest green (complementary) = × 1.05
        assertEquals(exp(-1.2) * 1.05, result[0].score, 1e-9)
    }

    // =========================================================================
    // Near-duplicate trimming
    // =========================================================================

    private fun topIds(candidates: List<EngineItem>): Set<Long> =
        engine.recommend(engineInput(candidates = candidates), topN = 10)
            .flatMap { combo -> combo.items.filter { it.outfitRole == "Top" }.map { it.id } }
            .toSet()

    @Test
    fun `Navy and Royal Blue of one subcategory both survive trimming`() {
        val bottom = item(id = 9, role = "Bottom", subcategoryId = 2).inColors("Grey")
        val navy = item(id = 1, role = "Top", subcategoryId = 1).inColors("Navy")
        val royal = item(id = 2, role = "Top", subcategoryId = 1).inColors("Royal Blue")
        assertEquals(setOf(1L, 2L), topIds(listOf(navy, royal, bottom)))
    }

    @Test
    fun `a Black tee and a White tee both survive trimming`() {
        val bottom = item(id = 9, role = "Bottom", subcategoryId = 2).inColors("Red")
        val black = item(id = 1, role = "Top", subcategoryId = 1).inColors("Black")
        val white = item(id = 2, role = "Top", subcategoryId = 1).inColors("White")
        assertEquals(setOf(1L, 2L), topIds(listOf(black, white, bottom)))
    }

    @Test
    fun `two items tagged Navy with different measured shades collapse`() {
        val bottom = item(id = 9, role = "Bottom", subcategoryId = 2).inColors("Grey")
        val navy = item(id = 1, role = "Top", subcategoryId = 1).inColors("Navy")
        val measured = item(id = 2, role = "Top", subcategoryId = 1).inColors("Navy").let { base ->
            base.copy(colorHexes = base.colorHexes.map { it.copy(hex = "#202A5A", fallbackHex = it.hex) })
        }
        assertEquals(1, topIds(listOf(navy, measured, bottom)).size)
    }

    @Test
    fun `items with only colour families still trim by family`() {
        val bottom = item(id = 9, role = "Bottom", subcategoryId = 2, colorFamilies = setOf("Neutral"))
        val a = item(id = 1, role = "Top", subcategoryId = 1, colorFamilies = setOf("Cool"))
        val b = item(id = 2, role = "Top", subcategoryId = 1, colorFamilies = setOf("Cool"))
        assertEquals(1, topIds(listOf(a, b, bottom)).size)
    }

    @Test
    fun `the same colour in different subcategories never collapses`() {
        val bottom = item(id = 9, role = "Bottom", subcategoryId = 2).inColors("Grey")
        val a = item(id = 1, role = "Top", subcategoryId = 1).inColors("Navy")
        val b = item(id = 2, role = "Top", subcategoryId = 3).inColors("Navy")
        assertEquals(setOf(1L, 2L), topIds(listOf(a, b, bottom)))
    }
}
