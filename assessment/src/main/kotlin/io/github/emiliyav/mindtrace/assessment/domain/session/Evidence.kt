package io.github.emiliyav.mindtrace.assessment.domain.session

import java.util.UUID

data class Evidence(val answerId: UUID, val excerpt: String) {
    init {
        require(excerpt.isNotBlank())
    }
}
