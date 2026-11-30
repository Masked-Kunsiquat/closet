package com.closet.features.recommendations.engine

import com.closet.core.data.weather.WarmthLevel
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayPlanTest {

    private fun tee(id: Long) = item(id, "Top", subcategoryName = "T-Shirt", warmthLevel = WarmthLevel.LIGHT)
    private fun trousers(id: Long) = item(id, "Bottom", subcategoryName = "Trousers", warmthLevel = WarmthLevel.MEDIUM)
    private fun boot(id: Long, rainReady: Boolean = false) =
        item(id, "Footwear", subcategoryName = "Boots", rainReady = rainReady)

    @Test
    fun `need is zero at 18 degrees and above`() {
        assertEquals(0.0, Warmth.need(18.0, false))
        assertEquals(0.0, Warmth.need(25.0, false))
    }

    @Test
    fun `need follows the calibrated slope`() {
        assertEquals(0.32, Warmth.need(10.0, false), 1e-9)
        assertEquals(0.72, Warmth.need(0.0, false), 1e-9)
        assertEquals(1.12, Warmth.need(-10.0, false), 1e-9)
    }

    @Test
    fun `wind lowers the effective temperature by three degrees`() {
        assertEquals(Warmth.need(7.0, false), Warmth.need(10.0, true), 1e-9)
    }

    @Test
    fun `clo is strictly ordered by level`() {
        val clos = WarmthLevel.entries.map(Warmth::clo)
        assertEquals(0.0, clos.first())
        assertTrue(clos.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun `one known temperature is both low and high`() {
        val low = planDay(engineInput(weather = weather(tempLow = 4.0)))
        assertEquals(4.0, low.lowC)
        assertEquals(4.0, low.highC)
        val high = planDay(engineInput(weather = weather(tempHigh = 4.0)))
        assertEquals(4.0, high.lowC)
        assertEquals(4.0, high.highC)
    }

    @Test
    fun `warmth follows the low and not the mean`() {
        val plan = planDay(engineInput(weather = weather(tempLow = 2.0, tempHigh = 16.0)))
        assertEquals(Warmth.need(2.0, false), assertNotNull(plan.warmthNeedClo), 1e-9)
        assertEquals(0.64, plan.warmthNeedClo!!, 1e-9)
    }

    @Test
    fun `no temperatures means no weather requirements`() {
        val plan = planDay(
            engineInput(
                candidates = listOf(boot(1, rainReady = true)),
                weather = weather(isRaining = true),
            ),
        )
        assertFalse(Requirement.WARMTH in plan.active)
        assertFalse(Requirement.NOT_TOO_WARM in plan.active)
        assertFalse(Requirement.RAIN in plan.active)
        assertNull(plan.warmthNeedClo)
    }

    @Test
    fun `rain requires owned rain gear`() {
        val w = weather(tempLow = 8.0, tempHigh = 12.0, isRaining = true)
        val none = planDay(engineInput(candidates = listOf(tee(1), trousers(2), boot(3)), weather = w))
        assertFalse(Requirement.RAIN in none.active)

        val coat = item(4, "Outerwear", subcategoryName = "Raincoat", rainReady = true, isClean = false)
        val owned = planDay(engineInput(candidates = listOf(tee(1), trousers(2), boot(3), coat), weather = w))
        assertContains(owned.active, Requirement.RAIN)
    }

    @Test
    fun `warm rain needs no rain gear`() {
        val plan = planDay(
            engineInput(
                candidates = listOf(boot(1, rainReady = true)),
                weather = weather(tempLow = 21.0, tempHigh = 25.0, isRaining = true),
            ),
        )
        assertFalse(Requirement.RAIN in plan.active)
    }

    @Test
    fun `wind chills the low for rain and warmth`() {
        // A 21 C low is warm rain on a calm day, but wind makes it an effective 18 C.
        val rain = planDay(
            engineInput(
                candidates = listOf(boot(1, rainReady = true)),
                weather = weather(tempLow = 21.0, tempHigh = 25.0, isRaining = true, isWindy = true),
            ),
        )
        assertContains(rain.active, Requirement.RAIN)

        // A 5 C windy low needs the warmth of an effective 2 C: 0.64 clo, not the calm 0.52.
        val cold = planDay(engineInput(weather = weather(tempLow = 5.0, tempHigh = 9.0, isWindy = true)))
        val need = assertNotNull(cold.warmthNeedClo)
        assertEquals(Warmth.need(5.0, true), need, 1e-9)
        assertEquals(0.64, need, 1e-9)
        assertNotEquals(Warmth.need(5.0, false), need)
    }

    @Test
    fun `warmth needs an owned way to reach it`() {
        val w = weather(tempLow = -10.0, tempHigh = -5.0)
        val thin = planDay(engineInput(candidates = listOf(tee(1), trousers(2)), weather = w))
        assertFalse(Requirement.WARMTH in thin.active)

        val coat = item(3, "Outerwear", subcategoryName = "Coat", warmthLevel = WarmthLevel.WARM)
        val sweater = item(4, "Top", subcategoryName = "Sweater", warmthLevel = WarmthLevel.MEDIUM)
        val full = planDay(engineInput(candidates = listOf(tee(1), trousers(2), coat, sweater), weather = w))
        assertContains(full.active, Requirement.WARMTH)
    }

    private val layered get() = listOf(
        tee(1),
        trousers(2),
        item(3, "Top", subcategoryName = "Cardigan", warmthLevel = WarmthLevel.LIGHT),
        item(4, "Outerwear", subcategoryName = "Jacket", warmthLevel = WarmthLevel.MEDIUM),
    )

    @Test
    fun `a warm afternoon makes warmth a preference`() {
        val plan = planDay(engineInput(candidates = layered, weather = weather(tempLow = 15.0, tempHigh = 29.0)))
        assertFalse(Requirement.WARMTH in plan.active)
        assertEquals(Warmth.need(15.0, false), assertNotNull(plan.warmthNeedClo), 1e-9)
        assertContains(plan.active, Requirement.NOT_TOO_WARM)
    }

    @Test
    fun `a high of exactly the threshold makes warmth a preference`() {
        val high = Warmth.WARMTH_REQUIRED_BELOW_HIGH_C
        val plan = planDay(engineInput(candidates = layered, weather = weather(tempLow = 15.0, tempHigh = high)))
        assertFalse(Requirement.WARMTH in plan.active)
    }

    @Test
    fun `a cool day keeps warmth required`() {
        val plan = planDay(engineInput(candidates = layered, weather = weather(tempLow = 15.0, tempHigh = 23.0)))
        assertContains(plan.active, Requirement.WARMTH)
    }

    @Test
    fun `the planner rounds the need to centi-clo as assembly does`() {
        // At a calm 0.5 C low the need is 0.7000000000000001 clo: 70 centi-clo, like assembly's window.
        val need = Warmth.need(0.5, false)
        assertTrue(Warmth.reachesNeed(70, need))
        assertFalse(Warmth.reachesNeed(69, need))

        // A LIGHT tee + a NONE bottom + a MEDIUM jacket is a 70-centi-clo owned bound.
        val owned = listOf(
            tee(1),
            item(2, "Bottom", subcategoryName = "Shorts"),
            item(3, "Outerwear", subcategoryName = "Jacket", warmthLevel = WarmthLevel.MEDIUM),
        )
        val plan = planDay(engineInput(candidates = owned, weather = weather(tempLow = 0.5, tempHigh = 6.0)))
        assertContains(plan.active, Requirement.WARMTH)
    }

    @Test
    fun `the owned bound counts the bottom`() {
        // Need 0.72 at 0 C. Tee 0.25 + coat 0.25 alone is 0.50; with MEDIUM trousers 0.95.
        val coat = item(3, "Outerwear", subcategoryName = "Jacket", warmthLevel = WarmthLevel.LIGHT)
        val plan = planDay(engineInput(candidates = listOf(tee(1), trousers(2), coat), weather = weather(tempLow = 0.0, tempHigh = 6.0)))
        assertContains(plan.active, Requirement.WARMTH)
    }

    @Test
    fun `the owned bound counts a one-piece`() {
        // Need 0.52 at 5 C; three WARM dresses (0.75) and no coat reach it.
        val dresses = (1L..3L).map { item(it, "OnePiece", subcategoryName = "Dress", warmthLevel = WarmthLevel.WARM) }
        val plan = planDay(engineInput(candidates = dresses, weather = weather(tempLow = 5.0, tempHigh = 12.0)))
        assertContains(plan.active, Requirement.WARMTH)
    }

    @Test
    fun `the owned bound counts shoes but not open shoes on a cold day`() {
        // Need 0.52 at 5 C. A NONE tee and bottom with MEDIUM boots reach 0.45 only; WARM boots 0.75.
        val core = listOf(item(1, "Top", subcategoryName = "T-Shirt"), item(2, "Bottom", subcategoryName = "Shorts"))
        val w = weather(tempLow = 5.0, tempHigh = 12.0)
        val boots = item(3, "Footwear", subcategoryName = "Boots", warmthLevel = WarmthLevel.WARM)
        assertContains(planDay(engineInput(candidates = core + boots, weather = w)).active, Requirement.WARMTH)
        val sandals = item(3, "Footwear", subcategoryName = "Sandals", warmthLevel = WarmthLevel.WARM)
        assertFalse(Requirement.WARMTH in planDay(engineInput(candidates = core + sandals, weather = w)).active)
    }

    @Test
    fun `a mid-layer counts only over a base top`() {
        // Need 0.72 at 0 C. Sweater 0.45 + trousers 0.45 = 0.90 as the only top; a base tee under it adds 0.25.
        val w = weather(tempLow = 0.0, tempHigh = 6.0)
        val bottom = item(2, "Bottom", subcategoryName = "Shorts", warmthLevel = WarmthLevel.LIGHT)
        val sweater = item(3, "Top", subcategoryName = "Sweater", warmthLevel = WarmthLevel.MEDIUM)
        // Sweater 45 + shorts 25 = 70 < 72: not reached without a base top.
        assertFalse(Requirement.WARMTH in planDay(engineInput(candidates = listOf(bottom, sweater), weather = w)).active)
        // Tee 25 + sweater 45 + shorts 25 = 95.
        assertContains(planDay(engineInput(candidates = listOf(tee(1), bottom, sweater), weather = w)).active, Requirement.WARMTH)
    }

    @Test
    fun `loungewear needs no shoes`() {
        val shoes = listOf(boot(1))
        val lounge = planDay(engineInput(candidates = shoes, occasion = EngineOccasion(9, "Loungewear")))
        assertFalse(Requirement.FOOTWEAR in lounge.active)
        val casual = planDay(engineInput(candidates = shoes, occasion = EngineOccasion(2, "Casual")))
        assertContains(casual.active, Requirement.FOOTWEAR)
    }

    @Test
    fun `slots classify seeded subcategories`() {
        assertTrue(Slots.isMidLayer(item(1, "Top", subcategoryName = "Sweater")))
        assertFalse(Slots.isMidLayer(item(2, "Top", subcategoryName = "T-Shirt")))
        assertFalse(Slots.isMidLayer(item(3, "Outerwear", subcategoryName = "Sweater")))
        assertTrue(Slots.isBaseTop(item(4, "Top", subcategoryName = "Polo")))
        assertTrue(Slots.isWarmthAccessory(item(5, "Accessory", subcategoryName = "Scarf")))
        assertFalse(Slots.isWarmthAccessory(item(6, "Accessory", subcategoryName = "Watch")))
    }
}
