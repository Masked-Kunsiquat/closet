package com.closet.features.recommendations

import com.closet.features.recommendations.engine.EngineOccasion
import com.closet.features.recommendations.engine.EngineResult
import com.closet.features.recommendations.engine.Requirement.FOOTWEAR
import com.closet.features.recommendations.engine.Requirement.OCCASION
import com.closet.features.recommendations.engine.Requirement.RAIN
import com.closet.features.recommendations.engine.Requirement.WARMTH
import com.closet.features.recommendations.model.RelaxationNote
import com.closet.features.recommendations.model.relaxationNotes
import kotlin.test.Test
import kotlin.test.assertEquals

class RelaxationNoteTest {

    private val work = EngineOccasion(2, "Work/Business")

    @Test
    fun `notes follow priority order`() {
        val notes = relaxationNotes(EngineResult(emptyList(), setOf(RAIN, OCCASION, WARMTH)), work)
        assertEquals(listOf(OCCASION, WARMTH, RAIN), notes.map { it.requirement })
    }

    @Test
    fun `in wash comes from the engine`() {
        val notes = relaxationNotes(EngineResult(emptyList(), setOf(RAIN, WARMTH), washWouldKeep = setOf(RAIN)), null)
        assertEquals(
            listOf(RelaxationNote(WARMTH, inWash = false), RelaxationNote(RAIN, inWash = true)),
            notes,
        )
    }

    @Test
    fun `the occasion note carries its name`() {
        val notes = relaxationNotes(EngineResult(emptyList(), setOf(OCCASION, FOOTWEAR)), work)
        assertEquals("Work/Business", notes.single { it.requirement == OCCASION }.occasionName)
        assertEquals(null, notes.single { it.requirement == FOOTWEAR }.occasionName)
    }

    @Test
    fun `an occasion note without a name is dropped`() {
        val notes = relaxationNotes(EngineResult(emptyList(), setOf(OCCASION, RAIN)), null)
        assertEquals(listOf(RAIN), notes.map { it.requirement })
    }
}
