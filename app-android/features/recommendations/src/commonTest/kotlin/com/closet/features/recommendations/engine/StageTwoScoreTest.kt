package com.closet.features.recommendations.engine

import com.closet.core.data.weather.WarmthLevel
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals

/** Stage 2's mild preferences: warmth fit, season, dirty items and relaxed requirements. */
class StageTwoScoreTest {

    private val engine = OutfitRecommendationEngine()

    private val top = item(1, "Top")
    private val bottom = item(2, "Bottom")
    private val shoes = item(3, "Footwear")
    private val coat = item(4, "Outerwear", warmthLevel = WarmthLevel.WARM)
    private val rainBoots = item(5, "Footwear", rainReady = true)

    private fun score(items: List<EngineItem>, context: StageTwoContext = StageTwoContext.NEUTRAL): Double =
        engine.scoreCombo(items, items.associate { it.id to 1.0 }, context, CoWearStats.EMPTY)

    @Test
    fun `a shoe-less outfit is not penalised on a strict rung`() {
        assertEquals(score(listOf(top, bottom, shoes)), score(listOf(top, bottom)), 1e-12)
    }

    @Test
    fun `relaxed footwear prefers shoes`() {
        val context = StageTwoContext(null, relaxedFootwearPreferred = true, relaxedRainPreferred = false)
        val shod = score(listOf(top, bottom, shoes), context)
        val bare = score(listOf(top, bottom), context)
        assertEquals(OutfitRecommendationEngine.RELAXED_PREFERENCE, bare / shod, 1e-12)
        assertEquals(score(listOf(top, bottom, shoes)), shod, 1e-12)
    }

    @Test
    fun `relaxed rain prefers rain-ready outerwear or footwear`() {
        val context = StageTwoContext(null, relaxedFootwearPreferred = false, relaxedRainPreferred = true)
        val ready = score(listOf(top, bottom, rainBoots), context)
        val notReady = score(listOf(top, bottom, shoes), context)
        assertEquals(score(listOf(top, bottom, rainBoots)), ready, 1e-12)
        assertEquals(OutfitRecommendationEngine.RELAXED_PREFERENCE, notReady / ready, 1e-12)
    }

    @Test
    fun `warmth fit penalises shortfall more than overshoot`() {
        val context = StageTwoContext(0.45, relaxedFootwearPreferred = false, relaxedRainPreferred = false)
        val tee = listOf(top, bottom)
        val coated = listOf(top, bottom, coat)
        assertEquals(exp(-0.9), score(tee, context) / score(tee), 1e-12)
        assertEquals(exp(-0.06), score(coated, context) / score(coated), 1e-12)
    }

    @Test
    fun `out-of-season items score 0_9 and untagged items are neutral`() {
        val input = engineInput(calendarSeason = "Winter")
        val summer = item(10, "Top", seasonNames = setOf("Summer"))
        val winter = item(11, "Top", seasonNames = setOf("Winter", "Autumn"))
        val allSeason = item(12, "Top", seasonNames = setOf("All Season"))
        val untagged = item(13, "Top")
        assertEquals(OutfitRecommendationEngine.OUT_OF_SEASON_ITEM, engine.itemScore(summer, input), 1e-12)
        assertEquals(0.90, OutfitRecommendationEngine.OUT_OF_SEASON_ITEM)
        assertEquals(1.0, engine.itemScore(winter, input), 1e-12)
        assertEquals(1.0, engine.itemScore(allSeason, input), 1e-12)
        assertEquals(1.0, engine.itemScore(untagged, input), 1e-12)
        assertEquals(1.0, engine.itemScore(summer, engineInput()), 1e-12)
    }

    @Test
    fun `a dirty item ranks an outfit below its clean twin`() {
        val clean = score(listOf(top, bottom))
        val dirty = score(listOf(top, bottom.copy(isClean = false)))
        assertEquals(OutfitRecommendationEngine.DIRTY_OUTFIT, dirty / clean, 1e-12)
        assertEquals(0.80, OutfitRecommendationEngine.DIRTY_OUTFIT)
    }
}
