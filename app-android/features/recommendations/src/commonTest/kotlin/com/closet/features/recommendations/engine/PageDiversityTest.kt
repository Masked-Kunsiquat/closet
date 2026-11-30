package com.closet.features.recommendations.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Two-stage engine (#147): the shown page holds outfits that differ in at least two items. */
class PageDiversityTest {

    private val engine = OutfitRecommendationEngine()

    private fun combo(vararg ids: Long, score: Double = 1.0) = OutfitCombo(
        items = ids.map { id ->
            item(
                id,
                role = when (id) {
                    in 1L..9L -> "Top"
                    in 10L..19L -> "Bottom"
                    else -> "Footwear"
                },
            )
        },
        score = score,
    )

    @Test
    fun `a one-item swap is not a different outfit`() {
        val a = combo(1, 10, 20)
        val shoesSwapped = combo(1, 10, 21)
        assertFalse(a.differsFrom(shoesSwapped))
        assertFalse(shoesSwapped.differsFrom(a))
        assertTrue(a.differsFrom(combo(2, 10, 21)))
        // An added item plus a swap is two differences.
        assertTrue(a.differsFrom(combo(1, 10, 21, 22)))
    }

    @Test
    fun `the shown page prefers outfits that differ in two items`() {
        val a = combo(1, 10, 20, score = 3.0)
        val aShoes = combo(1, 10, 21, score = 2.0)
        val b = combo(2, 11, 20, score = 1.0)
        val page = OutfitRecommendationEngine.pickShownPage(listOf(a, aShoes, b), 3)
        assertEquals(listOf(a, b, aShoes), page)
    }

    @Test
    fun `the page still fills when everything is similar`() {
        val v1 = combo(1, 10, 20, score = 3.0)
        val v2 = combo(1, 10, 21, score = 2.0)
        val v3 = combo(1, 10, 22, score = 1.0)
        val page = OutfitRecommendationEngine.pickShownPage(listOf(v1, v2, v3), 3)
        assertEquals(listOf(v1, v2, v3), page)
    }

    @Test
    fun `a shown core is skipped in the first pass`() {
        val a = combo(1, 10, 20, score = 3.0)
        val b = combo(2, 11, 21, score = 2.0)
        val page = OutfitRecommendationEngine.pickShownPage(listOf(a, b), 1, shownCores = setOf(setOf(1L, 10L)))
        assertEquals(listOf(b), page)
    }

    @Test
    fun `the engine's shown page differs in two items when it can`() {
        // Cores (1 10) and (2 10) share the bottom: they differ only when the shoes differ too.
        val input = engineInput(
            candidates = listOf(
                item(1, "Top", subcategoryName = "T-Shirt"),
                item(2, "Top", subcategoryName = "Shirt"),
                item(10, "Bottom", subcategoryName = "Jeans"),
                item(20, "Footwear", subcategoryName = "Sneakers"),
                item(21, "Footwear", subcategoryName = "Boots"),
            ),
        )
        val page = engine.recommend(input, shownPage = true)
        assertEquals(3, page.size)
        assertTrue(page[0].differsFrom(page[1]), "first two: ${page.map { it.key() }}")
    }

    @Test
    fun `topN 10 keeps core diversity only`() {
        val input = engineInput(
            candidates = listOf(
                item(1, "Top", subcategoryName = "T-Shirt").inColors("Black"),
                item(2, "Top", subcategoryName = "Shirt").inColors("White"),
                item(3, "Top", subcategoryName = "Polo").inColors("Red"),
                item(10, "Bottom", subcategoryName = "Jeans").inColors("Navy"),
                item(11, "Bottom", subcategoryName = "Chinos").inColors("Beige"),
                item(20, "Footwear", subcategoryName = "Sneakers").inColors("White"),
                item(21, "Footwear", subcategoryName = "Boots").inColors("Brown"),
                item(30, "Outerwear", subcategoryName = "Jacket").inColors("Black"),
            ),
            weather = weather(tempLow = 14.0, tempHigh = 18.0),
        )
        val keys = engine.recommend(input, topN = 10, shownPage = false).map { it.key() }
        assertEquals(EXPECTED_TOP_10, keys)
    }

    private companion object {
        /** The order this fixture had before the shown page existed (#147, Task 6). */
        val EXPECTED_TOP_10: List<Set<Long>> = listOf(
            setOf(1L, 10L, 20L), setOf(1L, 11L, 20L), setOf(2L, 10L, 20L), setOf(2L, 11L, 20L),
            setOf(3L, 10L, 20L), setOf(3L, 11L, 20L), setOf(1L, 10L, 21L), setOf(1L, 10L, 30L, 20L),
            setOf(1L, 10L, 30L, 21L), setOf(1L, 11L, 21L),
        )
    }
}
