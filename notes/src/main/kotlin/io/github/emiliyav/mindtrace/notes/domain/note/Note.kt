package io.github.emiliyav.mindtrace.notes.domain.note

import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import java.time.Duration
import java.time.Instant
import java.util.UUID

class Note private constructor(
    val id: UUID,
    val ownerId: UUID,
    initialVersion: NoteVersion
) {
    var currentVersion: NoteVersion = initialVersion
        private set
    var preparationStatus: PreparationStatus = PreparationStatus.PENDING
        private set
    var blueprintId: UUID? = null
        private set
    var preparationMessage: String? = null
        private set
    var preparationAttemptId: UUID? = null
        private set

    var preparationLeaseUntil: Instant? = null
        private set

    fun edit(title: String, content: String, now: Instant): NoteVersion {
        require(!now.isBefore(currentVersion.createdAt))
        val next = NoteVersion(UUID.randomUUID(), id, currentVersion.number + 1, title, content, now)
        currentVersion = next
        preparationStatus = PreparationStatus.PENDING
        blueprintId = null
        preparationMessage = null
        preparationAttemptId = null
        preparationLeaseUntil = null
        return next
    }

    fun beginPreparation(attemptId: UUID): UUID {
        check(preparationStatus in setOf(PreparationStatus.PENDING, PreparationStatus.INSUFFICIENT, PreparationStatus.ANALYSIS_FAILED))
        preparationStatus = PreparationStatus.PREPARING
        preparationAttemptId = attemptId
        preparationMessage = null
        return currentVersion.id
    }

    fun claimPreparation(attemptId: UUID, now: Instant, lease: Duration): Boolean {
        require(!lease.isNegative && !lease.isZero)
        if (isReadyForReview()) return false
        if (preparationStatus == PreparationStatus.PREPARING) {
            if (preparationLeaseUntil?.isAfter(now) == true) return false
            preparationAttemptId = attemptId
        } else {
            beginPreparation(attemptId)
        }
        preparationLeaseUntil = now.plus(lease)
        return true
    }

    fun acceptBlueprint(blueprint: AssessmentBlueprint, attemptId: UUID) {
        verifyPreparation(blueprint.noteVersionId, attemptId)
        require(blueprint.noteId == id)
        require(blueprint.knowledgeItems.all { item -> item.sourceFragments.all { it in currentVersion.content } })
        blueprintId = blueprint.id
        preparationStatus = PreparationStatus.READY
        preparationAttemptId = null
        preparationLeaseUntil = null
    }

    fun rejectPreparation(versionId: UUID, attemptId: UUID, insufficient: Boolean, message: String) {
        verifyPreparation(versionId, attemptId)
        require(message.isNotBlank())
        preparationStatus = if (insufficient) PreparationStatus.INSUFFICIENT else PreparationStatus.ANALYSIS_FAILED
        preparationMessage = message
        preparationAttemptId = null
        preparationLeaseUntil = null
    }

    fun isReadyForReview(): Boolean = preparationStatus == PreparationStatus.READY && blueprintId != null

    private fun verifyPreparation(versionId: UUID, attemptId: UUID) {
        check(preparationStatus == PreparationStatus.PREPARING)
        check(versionId == currentVersion.id && attemptId == preparationAttemptId)
    }

    companion object {
        fun restore(
            id: UUID,
            ownerId: UUID,
            currentVersion: NoteVersion,
            status: PreparationStatus,
            blueprintId: UUID?,
            message: String?,
            attemptId: UUID?,
            leaseUntil: Instant?
        ): Note {
            require(currentVersion.noteId == id)
            require((status == PreparationStatus.READY) == (blueprintId != null))
            require((status == PreparationStatus.PREPARING) == (attemptId != null))
            require(leaseUntil == null || status == PreparationStatus.PREPARING)
            return Note(id, ownerId, currentVersion).also {
                it.preparationStatus = status
                it.blueprintId = blueprintId
                it.preparationMessage = message
                it.preparationAttemptId = attemptId
                it.preparationLeaseUntil = leaseUntil
            }
        }

        fun create(ownerId: UUID, title: String, content: String, now: Instant, id: UUID = UUID.randomUUID()): Note {
            return Note(id, ownerId, NoteVersion(UUID.randomUUID(), id, 1, title, content, now))
        }
    }
}
