package com.closet.features.recommendations.engine

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeatherFitPriorTest {

    @Test
    fun `bare item without weather attributes returns null prior`() {
        val bare = item(id = 1, role = "Top")
        assertNull(WeatherFitPrior.forItem(bare))
    }

    @Test
    fun `rain priors mark suede sandals unsuitable and a nylon jacket suitable`() {
        val suedeSandals = item(
            id = 1,
            role = "Footwear",
            subcategoryName = "Sandals",
            materials = setOf("Suede"),
        )
        val nylonJacket = item(
            id = 2,
            role = "Outerwear",
            subcategoryName = "Jacket",
            materials = setOf("Nylon"),
        )
        val sandalsPct = assertNotNull(WeatherFitPrior.forItem(suedeSandals)).rainSuitabilityPct
        val jacketPct = assertNotNull(WeatherFitPrior.forItem(nylonJacket)).rainSuitabilityPct
        assertTrue(sandalsPct < 0.20, "sandals rain prior $sandalsPct")
        assertTrue(jacketPct >= 0.75, "jacket rain prior $jacketPct")
    }
}
