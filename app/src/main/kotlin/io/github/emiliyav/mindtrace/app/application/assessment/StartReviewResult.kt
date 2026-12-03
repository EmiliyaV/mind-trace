package io.github.emiliyav.mindtrace.app.application.assessment

import io.github.emiliyav.mindtrace.assessment.domain.session.ReviewSession

sealed interface StartReviewResult {
    val session: ReviewSession
    data class Started(override val session: ReviewSession) : StartReviewResult
    data class Existing(override val session: ReviewSession) : StartReviewResult
}
