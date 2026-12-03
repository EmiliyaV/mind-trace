package io.github.emiliyav.mindtrace.contracts

import io.github.emiliyav.mindtrace.assessment.domain.evaluation.KnowledgeGrade
import io.github.emiliyav.mindtrace.assessment.domain.session.AnswerOrigin
import io.github.emiliyav.mindtrace.assessment.domain.session.EvidenceStatus
import io.github.emiliyav.mindtrace.assessment.domain.session.KnowledgeObservation
import io.github.emiliyav.mindtrace.assessment.domain.session.KnowledgeProgress
import io.github.emiliyav.mindtrace.assessment.domain.session.MasteryStatus
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.blueprint.KnowledgeItem
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import java.time.Instant
import java.util.UUID
import io.github.emiliyav.mindtrace.assessment.domain.session.Answer as DomainAnswer
import io.github.emiliyav.mindtrace.assessment.domain.session.Evidence as DomainEvidence
import io.github.emiliyav.mindtrace.assessment.domain.session.Question as DomainQuestion
import io.github.emiliyav.mindtrace.notes.domain.blueprint.Aspect as DomainAspect

fun NoteVersion.wire(): PrepareRequest = PrepareRequest.newBuilder()
    .setVersionId(id.toString())
    .setNoteId(noteId.toString())
    .setNumber(number)
    .setTitle(title)
    .setContent(content)
    .setCreatedAt(createdAt.toString())
    .build()

fun PrepareRequest.domain(): NoteVersion = NoteVersion(
    UUID.fromString(versionId),
    UUID.fromString(noteId),
    number,
    title,
    content,
    Instant.parse(createdAt),
)

fun AssessmentBlueprint.wire(): Blueprint = Blueprint.newBuilder()
    .setId(id.toString())
    .setNoteId(noteId.toString())
    .setVersionId(noteVersionId.toString())
    .setTopic(topic)
    .addAllAspects(aspects.map { it.wire() })
    .build()

fun Blueprint.domain(): AssessmentBlueprint = AssessmentBlueprint(
    UUID.fromString(id),
    UUID.fromString(noteId),
    UUID.fromString(versionId),
    topic,
    aspectsList.map { it.domain() },
)

fun DomainAspect.wire(): Aspect = Aspect.newBuilder()
    .setId(id.toString())
    .setTitle(title)
    .addAllItems(knowledgeItems.map { it.wire() })
    .build()

fun Aspect.domain(): DomainAspect = DomainAspect(
    UUID.fromString(id),
    title,
    itemsList.map { it.domain() },
)

fun KnowledgeItem.wire(): Knowledge = Knowledge.newBuilder()
    .setId(id.toString())
    .setDescription(description)
    .addAllCriteria(criteria)
    .setExpectedAnswer(expectedAnswer)
    .setWeight(weight)
    .setRequired(required)
    .addAllSourceFragments(sourceFragments)
    .build()

fun Knowledge.domain(): KnowledgeItem = KnowledgeItem(
    UUID.fromString(id),
    description,
    criteriaList,
    expectedAnswer,
    weight,
    required,
    sourceFragmentsList,
)

fun DomainEvidence.wire(): Evidence = Evidence.newBuilder()
    .setAnswerId(answerId.toString())
    .setExcerpt(excerpt)
    .build()

fun Evidence.domain(): DomainEvidence = DomainEvidence(
    UUID.fromString(answerId),
    excerpt,
)

fun KnowledgeProgress.wire(): Progress = Progress.newBuilder()
    .setKnowledgeId(knowledgeId.toString())
    .setMasteryStatus(masteryStatus.name)
    .setEvidenceStatus(evidenceStatus.name)
    .addAllEvidence(evidence.map { it.wire() })
    .build()

fun Progress.domain(): KnowledgeProgress = KnowledgeProgress(
    UUID.fromString(knowledgeId),
    MasteryStatus.valueOf(masteryStatus),
    EvidenceStatus.valueOf(evidenceStatus),
    evidenceList.map { it.domain() },
)

fun DomainAnswer.wire(): Answer = Answer.newBuilder()
    .setId(id.toString())
    .setText(text)
    .apply { this@wire.questionId?.let { setQuestionId(it.toString()) } }
    .setOrigin(origin.name)
    .setSubmittedAt(submittedAt.toString())
    .build()

fun Answer.domain(): DomainAnswer = DomainAnswer(
    UUID.fromString(id),
    text,
    if (hasQuestionId()) UUID.fromString(questionId) else null,
    AnswerOrigin.valueOf(origin),
    Instant.parse(submittedAt),
)

fun DomainQuestion.wire(): Question = Question.newBuilder()
    .setId(id.toString())
    .setKnowledgeId(knowledgeId.toString())
    .setGoal(goal)
    .setText(text)
    .setLeading(leading)
    .build()

fun Question.domain(): DomainQuestion = DomainQuestion(
    UUID.fromString(id),
    UUID.fromString(knowledgeId),
    goal,
    text,
    leading,
)

fun KnowledgeObservation.wire(): Observation = Observation.newBuilder()
    .setKnowledgeId(knowledgeId.toString())
    .setMasteryStatus(masteryStatus.name)
    .setEvidenceStatus(evidenceStatus.name)
    .addAllExcerpts(excerpts)
    .build()

fun Observation.domain(): KnowledgeObservation = KnowledgeObservation(
    UUID.fromString(knowledgeId),
    MasteryStatus.valueOf(masteryStatus),
    EvidenceStatus.valueOf(evidenceStatus),
    excerptsList,
)

fun KnowledgeGrade.wire(): Grade = Grade.newBuilder()
    .setKnowledgeId(knowledgeId.toString())
    .setQuality(quality)
    .setEvidenceAnswerId(evidenceAnswerId.toString())
    .setExplanation(explanation)
    .build()

fun Grade.domain(): KnowledgeGrade = KnowledgeGrade(
    UUID.fromString(knowledgeId),
    quality,
    UUID.fromString(evidenceAnswerId),
    explanation,
)
