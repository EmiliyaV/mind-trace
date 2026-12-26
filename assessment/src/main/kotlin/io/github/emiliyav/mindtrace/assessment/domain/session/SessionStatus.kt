package io.github.emiliyav.mindtrace.assessment.domain.session

enum class SessionStatus {
    CREATED,
    FREE_RECALL,
    ANALYZING,
    QUESTIONING,
    EVALUATING,
    COMPLETED,
    INCOMPLETE,
    FAILED,
    INTERRUPTED,
    ABANDONED,
}

enum class ClosureReason { RESTARTED, EXPIRED, USER_STOPPED }

enum class MasteryStatus { UNOBSERVED, CORRECT, PARTIAL, INCORRECT, UNCERTAIN }

enum class EvidenceStatus { NOT_ASSESSED, INSUFFICIENT, SUFFICIENT }

enum class AnswerOrigin { FREE_RECALL, NEUTRAL_QUESTION, LEADING_QUESTION }
