# Application: contracts and implementation decisions

## Dependency injection and transactions

The selected variant B uses constructor injection for individual repositories and a single TransactionRunner with suspend execute(block: () -> T). The transaction body is deliberately non-suspending.

All repositories called inside execute must use the SAME transaction and database connection. The infrastructure implementation must acquire the connection, set autocommit false, bind it to a transaction-local context, execute the entire block without suspension on an appropriate blocking-I/O dispatcher, commit or rollback, and close/unbind in finally. Repository methods must not start independent transactions. The implementation must reject accidental transaction nesting or define explicit propagation rules. Reads and writes must return detached aggregate instances; no globally shared mutable aggregate cache. Error translation must map unique constraint violations to DuplicateRecord, not leak SQL errors to users.

Use Cases remain in app because they coordinate several feature modules; ports remain in the owning feature (notes, assessment, scheduling, users). No feature needs a reverse dependency on app. Constructor injection makes dependencies explicit. The repositories are not supplied by the transaction context.

## Repository operations

FindById, scoped lists, paginated findAll, existsById, insert, save and deleteById are available for mutable aggregate roots. Insert rejects duplicate identity; save updates an existing aggregate and must not silently insert. Offset >= 0 and limit > 0, with stable ordering, are repository contracts. LockById acquires a row-level write lock until transaction end. ReviewRepository.findContinuable returns at most one not-closed session per note (includes INCOMPLETE, FAILED and INTERRUPTED). Enforce one active session per note and one schedule per note in storage as well. Blueprint is immutable, so insert/read/delete only; NoteVersion is immutable and only inserted/read, deleted as part of note removal. CredentialRepository stores encoded hashes only.

Note deletion is a hard deletion under the note lock, including schedule, sessions/results, blueprints and versions. Do not expose standalone deletes for those historical objects to the client. Foreign keys between these aggregates must be designed for the transaction order, e.g. deferred constraints for cyclic references between note/current version/blueprint and session/repetition. NoteRepository.deleteById must remove its own versions. No other user's notes may be removed. Expired/outstanding external responses cannot recreate a deleted note.

## Workflow guarantees

- Note preparation: claim a specific version and attempt in a short transaction, LLM outside it, verify ownership/current attempt, write Blueprint + initial schedule atomically. Editing clears the current claim. Historical Blueprint is unchanged.
- Review: session contains persisted phase, answers, questions, progress, result, continuation information and external operation claim. Acquire the note row lock before changes. Every LLM operation has an operation UUID and lease, with a second ownership/token check before applying the result. A new claim after lease expiry supersedes the old one. Pause/abandon clears the claim. Cancellation leaves a claim recoverable after lease expiry. Configure adapter timeouts shorter than leases; duplicate external requests remain possible after lease expiry/crash, but stale results cannot modify persisted state.
- Validated domain application errors from external payloads become FAILED (or leave optional preliminary evaluation INCOMPLETE); actual database exceptions are not misclassified as LLM errors. Failure must be recorded in a new transaction after the failed write transaction has rolled back.
- Final evaluation and schedule change are in a single transaction. An already completed session is never scored again. An assessment of a historical note version does not modify the current schedule (preserves previous behavior). The policy for schedule reset on editing, early review and cycles after the last repetition remains a product choice.
- Audio: validate size/content type, verify session stage, invoke transcription outside transaction, then use the same text-answer use case. No audio persistence. Same answer ID prevents duplicate saved answers; duplicate concurrent audio calls before transcription completes may still invoke STT twice. In this case conflicting transcripts using the same ID cannot both be saved. Infrastructure must validate actual media format/duration and handle timeouts.
- INCOMPLETE: continue with preserved evidence and history. Each continuation has a new question budget; the default maximum two additional rounds is provisional, configurable via ReviewPolicy. Existing session expiry still applies; repeated goals are rejected by domain equality check, and LLM sees previous targets. Optional preliminary result is never used for scheduling. Resume resets preliminary result. Semantic duplicate detection is not perfect.
- Contexts: analyze receives Blueprint, progress, related question, current answer; question generation receives target, its progress, previous questions for this target and relevant evidence answers; grade receives evidence answers and states, not all unrelated history.
- Users: local-auth ports for password hashing and issuing tokens, registration and login, time zone updates, account lookup. Password length 12–256 is a provisional policy. Store only encoded password hashes, use a well-established password hashing library, verify even missing users via a dummy hash to avoid trivial timing differences. Enforce unique normalized emails in the database. Token verification is a future Presentation/Infrastructure responsibility; ownerId/userId must be taken from verified identity and never blindly trusted from request bodies. Hashing and token issuance are outside the database transaction.

## Persistence rehydration

Note.restore reconstructs metadata and claim; ReviewSession.snapshot/restore supplies a detached state representation and validates basic invariants; RepetitionSchedule.restore preserves its actual IDs, history and policy. AssessmentResult is constructed in the assessment module with its existing internal constructor. The infrastructure mappings must persist all fields, including policy parameters and lease information. These are domain rehydration APIs, not transport DTOs.

## Scope

This patch completes Application contracts and orchestration for the chosen core workflows, plus necessary domain changes and tests. It does not implement JDBC repositories, migrations, real auth/security/token adapters, Ktor routes, LLM HTTP client, STT service, background jobs or Kafka/Outbox. User-visible notification delivery beyond the due/planned queries remains unspecified. All external ports require real adapters in the next stage. Add database integration tests for locking, rollback, FK deletion, active session uniqueness, persistence restoration and stale results across restarts. The tests included here use in-memory doubles, not production persistence.

## Configuration examples

Repository names and application paths are below `<base>.<module>.application`; cross-module orchestrators are in `<base>.app.application`. Base package is detected from the existing KnowledgeItem file. No surname replacement is required.
