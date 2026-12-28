package com.novadub.core.ai.voice

import com.novadub.core.model.TeluguVoiceProfile
import com.novadub.core.model.VoiceAssignment
import java.util.UUID

interface CharacterVoiceAssigner {
    fun assignDefaultVoices(
        projectId: String,
        speakerLabels: List<String>,
        availableVoices: List<TeluguVoiceProfile>,
        existingAssignments: List<VoiceAssignment>
    ): List<VoiceAssignment>
}

/**
 * Deterministic, real utility that maps project speaker labels to natural Telugu voice catalog entries
 * while strictly preserving any locked user assignments.
 */
class DefaultCharacterVoiceAssigner : CharacterVoiceAssigner {
    override fun assignDefaultVoices(
        projectId: String,
        speakerLabels: List<String>,
        availableVoices: List<TeluguVoiceProfile>,
        existingAssignments: List<VoiceAssignment>
    ): List<VoiceAssignment> {
        if (availableVoices.isEmpty()) return existingAssignments

        val existingBySpeaker = existingAssignments.associateBy { it.speakerLabel.trim().lowercase() }
        val uniqueSpeakers = speakerLabels
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

        return uniqueSpeakers.mapIndexed { index, label ->
            val key = label.lowercase()
            val existing = existingBySpeaker[key]
            if (existing != null && existing.isLocked) {
                existing
            } else if (existing != null) {
                existing
            } else {
                val chosenVoice = availableVoices[index % availableVoices.size]
                VoiceAssignment(
                    id = UUID.randomUUID().toString(),
                    projectId = projectId,
                    speakerLabel = label,
                    voiceProfileId = chosenVoice.id,
                    voiceDisplayName = chosenVoice.displayName
                )
            }
        }
    }
}
