package com.closet.features.recommendations.engine

import com.closet.core.data.weather.WarmthLevel
import com.closet.features.recommendations.engine.Requirement.FOOTWEAR
import com.closet.features.recommendations.engine.Requirement.OCCASION
import com.closet.features.recommendations.engine.Requirement.RAIN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** PR 3 of #147: the engine says which relaxed requirements including the wash would have kept. */
class EngineWashReasonTest {

    private val engine = OutfitRecommendationEngine()

    private fun top(id: Long, sub: String, occasions: Set<Long> = emptySet(), isClean: Boolean = true) =
        item(id, "Top", subcategoryName = sub, occasionIds = occasions, isClean = isClean)

    private fun rainyWardrobe() = listOf(
        top(1, "T-Shirt"), top(2, "Shirt"), top(3, "Polo"),
        item(4, "Bottom", subcategoryName = "Jeans"),
        item(5, "Footwear", subcategoryName = "Sneakers"),
        item(6, "Outerwear", subcategoryName = "Raincoat", warmthLevel = WarmthLevel.MEDIUM, rainReady = true, isClean = false),
        item(7, "Outerwear", subcategoryName = "Jacket", warmthLevel = WarmthLevel.MEDIUM),
    )

    @Test
    fun `dirty rain gear is blamed on the wash`() {
        val input = engineInput(
            candidates = rainyWardrobe(),
            weather = weather(tempLow = 12.0, tempHigh = 15.0, isRaining = true),
        )
        val result = engine.recommendDetailed(input)
        assertTrue(RAIN in result.relaxed, "relaxed ${result.relaxed}")
        assertEquals(setOf(RAIN), result.washWouldKeep)
    }

    @Test
    fun `with the wash included nothing is blamed on the wash`() {
        val input = engineInput(
            candidates = rainyWardrobe(),
            weather = weather(tempLow = 12.0, tempHigh = 15.0, isRaining = true),
            includeWash = true,
        )
        val result = engine.recommendDetailed(input)
        assertFalse(RAIN in result.relaxed, "relaxed ${result.relaxed}")
        assertEquals(emptySet<Requirement>(), result.washWouldKeep)
    }

    @Test
    fun `open shoes on a cold day are not blamed on the wash`() {
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "Shirt"), top(3, "Polo"),
                item(4, "Bottom", subcategoryName = "Jeans"),
                item(5, "Footwear", subcategoryName = "Sandals"),
                item(6, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.WARM),
            ),
            weather = weather(tempLow = 4.0, tempHigh = 9.0),
        )
        val result = engine.recommendDetailed(input)
        assertTrue(FOOTWEAR in result.relaxed, "relaxed ${result.relaxed}")
        assertFalse(FOOTWEAR in result.washWouldKeep, "washWouldKeep ${result.washWouldKeep}")
    }

    @Test
    fun `a dirty occasion match is blamed on the wash`() {
        val work = 2L
        val casual = 1L
        val input = engineInput(
            candidates = listOf(
                top(1, "Shirt", occasions = setOf(work), isClean = false),
                top(2, "Shirt", occasions = setOf(work), isClean = false),
                top(7, "Blouse", occasions = setOf(work), isClean = false),
                top(3, "T-Shirt", occasions = setOf(casual)),
                top(4, "Polo", occasions = setOf(casual)),
                top(5, "T-Shirt", occasions = setOf(casual)),
                item(6, "Bottom", subcategoryName = "Trousers"),
            ),
            weather = weather(tempLow = 20.0, tempHigh = 25.0),
            occasion = EngineOccasion(work, "Work/Business"),
        )
        val result = engine.recommendDetailed(input)
        assertTrue(OCCASION in result.relaxed, "relaxed ${result.relaxed}")
        assertTrue(OCCASION in result.washWouldKeep, "washWouldKeep ${result.washWouldKeep}")
    }

    @Test
    fun `clean rain gear is not blamed on the wash`() {
        // 2 C in the rain: need 0.64 clo. The clean raincoat (MEDIUM) alone isn't warm enough, the clean
        // wool coat is but isn't rain-ready, so RAIN relaxes. Washing the sweater would let the raincoat
        // outfit reach the need, but the rain gear itself is clean: the note must not say it's in the wash.
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "T-Shirt"), top(3, "T-Shirt"),
                item(4, "Bottom", subcategoryName = "Jeans"),
                item(5, "Footwear", subcategoryName = "Sneakers"),
                item(6, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.WARM),
                item(7, "Outerwear", subcategoryName = "Raincoat", warmthLevel = WarmthLevel.MEDIUM, rainReady = true),
                item(8, "Top", subcategoryName = "Sweater", warmthLevel = WarmthLevel.MEDIUM, isClean = false),
            ),
            weather = weather(tempLow = 2.0, tempHigh = 6.0, isRaining = true),
        )
        val result = engine.recommendDetailed(input)
        assertTrue(RAIN in result.relaxed, "relaxed ${result.relaxed}")
        assertFalse(RAIN in result.washWouldKeep, "washWouldKeep ${result.washWouldKeep}")
    }

    @Test
    fun `nothing relaxed means nothing blamed`() {
        val input = engineInput(
            candidates = listOf(
                top(1, "T-Shirt"), top(2, "Shirt"), top(3, "Polo"),
                item(4, "Bottom", subcategoryName = "Jeans"),
                item(5, "Footwear", subcategoryName = "Sneakers"),
            ),
            weather = weather(tempLow = 22.0, tempHigh = 26.0),
        )
        val result = engine.recommendDetailed(input)
        assertEquals(emptySet<Requirement>(), result.relaxed)
        assertEquals(emptySet<Requirement>(), result.washWouldKeep)
    }
}
