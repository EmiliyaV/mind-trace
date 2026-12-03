package io.github.emiliyav.mindtrace.scheduling.domain.schedule

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

class RepetitionSchedule private constructor(
    val id: UUID,
    val noteId: UUID,
    val ownerId: UUID,
    val policy: SchedulingPolicy,
    initial: List<Repetition>,
) {
    private var entries = initial.toList()
    val repetitions: List<Repetition> get() = java.util.List.copyOf(entries)

    fun nextRepetition(): Repetition? = entries.filter { it.status == RepetitionStatus.PLANNED }.minByOrNull { it.dueDate }

    fun completeRepetition(repetitionId: UUID, sessionId: UUID, completedOn: LocalDate, score: Double): Boolean {
        require(score in 0.0..100.0)
        if (entries.any { it.sessionId == sessionId }) return false
        val target = requireNotNull(nextRepetition())
        require(target.id == repetitionId)
        val delay = ChronoUnit.DAYS.between(target.dueDate, completedOn).coerceAtLeast(0)
        val updated = entries.map { repetition ->
            when {
                repetition.id == target.id -> repetition.copy(
                    status = RepetitionStatus.COMPLETED,
                    completedOn = completedOn, sessionId = sessionId, score = score,
                )
                repetition.status == RepetitionStatus.PLANNED -> repetition.copy(dueDate = repetition.dueDate.plusDays(delay))
                else -> repetition
            }
        }.toMutableList()
        when {
            score < policy.weakThreshold -> {
                updated.replaceAll { if (it.status == RepetitionStatus.PLANNED) it.copy(status = RepetitionStatus.CANCELLED) else it }
                updated.addAll(newPlan(completedOn, policy))
            }
            score < policy.confidentThreshold -> {
                val extra = completedOn.plusDays(policy.extraDays)
                if (updated.none { it.status == RepetitionStatus.PLANNED && !it.dueDate.isAfter(extra) }) {
                    updated.add(Repetition(UUID.randomUUID(), extra))
                }
            }
        }
        check(
            updated.filter { it.status == RepetitionStatus.PLANNED }.map { it.dueDate }.distinct().size ==
                updated.count { it.status == RepetitionStatus.PLANNED },
        )
        entries = updated
        return true
    }

    companion object {
        fun restore(id: UUID, noteId: UUID, ownerId: UUID, policy: SchedulingPolicy, repetitions: List<Repetition>): RepetitionSchedule {
            require(repetitions.map { it.id }.distinct().size == repetitions.size)
            val planned = repetitions.filter { it.status == RepetitionStatus.PLANNED }
            require(planned.map { it.dueDate }.distinct().size == planned.size)
            val completed = repetitions.filter { it.status == RepetitionStatus.COMPLETED }
            require(completed.map { it.sessionId }.distinct().size == completed.size)
            return RepetitionSchedule(id, noteId, ownerId, policy, repetitions)
        }

        fun create(noteId: UUID, ownerId: UUID, readyOn: LocalDate, policy: SchedulingPolicy = SchedulingPolicy()): RepetitionSchedule =
            RepetitionSchedule(UUID.randomUUID(), noteId, ownerId, policy, newPlan(readyOn, policy))

        private fun newPlan(base: LocalDate, policy: SchedulingPolicy): List<Repetition> =
            policy.offsets.map { Repetition(UUID.randomUUID(), base.plusDays(it)) }
    }
}
