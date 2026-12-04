package com.closet.features.recommendations.model

import com.closet.features.recommendations.engine.EngineOccasion
import com.closet.features.recommendations.engine.EngineResult
import com.closet.features.recommendations.engine.Requirement

/**
 * One line of the relaxation note shown above the suggestions (spec §3, PR 3 of #147).
 *
 * @property requirement  The day's requirement that was relaxed.
 * @property inWash       True when letting items in the wash would have kept it, so the note
 *                        can say the items are in the wash ([EngineResult.washWouldKeep]).
 * @property occasionName The requested occasion's name, for an [Requirement.OCCASION] note.
 */
data class RelaxationNote(
    val requirement: Requirement,
    val inWash: Boolean,
    val occasionName: String? = null,
)

/**
 * The notes for [result]: one per relaxed requirement, in priority order ([Requirement.entries]).
 * An [Requirement.OCCASION] note needs the occasion's name; without one it is dropped.
 * [Requirement.NOT_TOO_WARM] is never blamed on the wash.
 */
fun relaxationNotes(result: EngineResult, occasion: EngineOccasion?): List<RelaxationNote> =
    Requirement.entries
        .filter { it in result.relaxed }
        .mapNotNull { requirement ->
            val inWash = requirement != Requirement.NOT_TOO_WARM && requirement in result.washWouldKeep
            when (requirement) {
                Requirement.OCCASION -> occasion?.name?.let { RelaxationNote(requirement, inWash, it) }
                else -> RelaxationNote(requirement, inWash)
            }
        }
