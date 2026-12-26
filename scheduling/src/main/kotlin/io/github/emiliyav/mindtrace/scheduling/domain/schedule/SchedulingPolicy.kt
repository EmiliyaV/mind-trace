package io.github.emiliyav.mindtrace.scheduling.domain.schedule

class SchedulingPolicy(
    offsets: List<Long> = listOf(1, 3, 7, 14, 30),
    val weakThreshold: Double = 50.0,
    val confidentThreshold: Double = 80.0,
    val extraDays: Long = 2,
) {
    val offsets: List<Long> = java.util.List.copyOf(offsets)

    init {
        require(this.offsets.isNotEmpty() && this.offsets.all { it > 0 })
        require(this.offsets.zipWithNext().all { (left, right) -> left < right })
        require(weakThreshold > 0.0 && confidentThreshold > weakThreshold && confidentThreshold <= 100.0)
        require(extraDays > 0)
    }
}
