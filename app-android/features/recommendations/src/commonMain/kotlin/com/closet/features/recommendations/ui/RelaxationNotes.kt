package com.closet.features.recommendations.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.closet.features.recommendations.engine.Requirement
import com.closet.features.recommendations.model.RelaxationNote
import com.closet.features.recommendations.resources.Res
import com.closet.features.recommendations.resources.recs_note_footwear_other
import com.closet.features.recommendations.resources.recs_note_footwear_wash
import com.closet.features.recommendations.resources.recs_note_not_too_warm
import com.closet.features.recommendations.resources.recs_note_occasion_other
import com.closet.features.recommendations.resources.recs_note_occasion_wash
import com.closet.features.recommendations.resources.recs_note_rain_other
import com.closet.features.recommendations.resources.recs_note_rain_wash
import com.closet.features.recommendations.resources.recs_note_warmth_other
import com.closet.features.recommendations.resources.recs_note_warmth_wash
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The relaxation note above the suggestions (spec §3, PR 3 of #147): one plain line per
 * requirement the engine relaxed, in priority order. Renders nothing when [notes] is empty.
 */
@Composable
fun RelaxationNotes(notes: List<RelaxationNote>, modifier: Modifier = Modifier) {
    if (notes.isEmpty()) return
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            notes.forEach { note ->
                Text(
                    text = note.occasionName?.let { stringResource(note.messageRes(), it) }
                        ?: stringResource(note.messageRes()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The copy for this note: the "in the wash" line when washing would have kept the requirement. */
internal fun RelaxationNote.messageRes(): StringResource = when (requirement) {
    Requirement.OCCASION -> if (inWash) Res.string.recs_note_occasion_wash else Res.string.recs_note_occasion_other
    Requirement.FOOTWEAR -> if (inWash) Res.string.recs_note_footwear_wash else Res.string.recs_note_footwear_other
    Requirement.WARMTH -> if (inWash) Res.string.recs_note_warmth_wash else Res.string.recs_note_warmth_other
    Requirement.RAIN -> if (inWash) Res.string.recs_note_rain_wash else Res.string.recs_note_rain_other
    Requirement.NOT_TOO_WARM -> Res.string.recs_note_not_too_warm
}
