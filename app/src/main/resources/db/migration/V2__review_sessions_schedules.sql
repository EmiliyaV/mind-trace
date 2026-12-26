CREATE TABLE repetition_schedules (
    id uuid PRIMARY KEY,
    note_id uuid NOT NULL UNIQUE,
    owner_id uuid NOT NULL,
    policy jsonb NOT NULL CHECK (jsonb_typeof(policy) = 'object'),
    UNIQUE (id, note_id),
    FOREIGN KEY (note_id, owner_id) REFERENCES notes(id, owner_id)
);

CREATE INDEX schedules_owner_idx ON repetition_schedules(owner_id);

CREATE TABLE repetitions (
    id uuid PRIMARY KEY,
    schedule_id uuid NOT NULL,
    note_id uuid NOT NULL,
    position integer NOT NULL CHECK (position >= 0),
    due_date date NOT NULL,
    status text NOT NULL CHECK (status IN ('PLANNED','COMPLETED','CANCELLED')),
    completed_on date,
    session_id uuid UNIQUE,
    score double precision,
    planned_due_date date GENERATED ALWAYS AS (CASE WHEN status = 'PLANNED' THEN due_date ELSE NULL END) STORED,
    UNIQUE (id, note_id),
    UNIQUE (schedule_id, position) DEFERRABLE INITIALLY DEFERRED,
    UNIQUE (schedule_id, planned_due_date) DEFERRABLE INITIALLY DEFERRED,
    FOREIGN KEY (schedule_id, note_id) REFERENCES repetition_schedules(id, note_id) ON DELETE CASCADE,
    CHECK (
        (status = 'COMPLETED' AND completed_on IS NOT NULL AND session_id IS NOT NULL AND score IS NOT NULL AND score BETWEEN 0 AND 100)
        OR
        (status <> 'COMPLETED' AND completed_on IS NULL AND session_id IS NULL AND score IS NULL)
    )
);

CREATE INDEX repetitions_due_idx ON repetitions(due_date) WHERE status = 'PLANNED';

CREATE TABLE review_sessions (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    note_id uuid NOT NULL,
    blueprint_id uuid NOT NULL,
    repetition_id uuid,
    created_at timestamptz NOT NULL,
    status text NOT NULL CHECK (status IN ('CREATED','FREE_RECALL','ANALYZING','QUESTIONING','EVALUATING','COMPLETED','INCOMPLETE','FAILED','INTERRUPTED','ABANDONED')),
    state jsonb NOT NULL CHECK (jsonb_typeof(state) = 'object' AND state ? 'schemaVersion' AND state->>'schemaVersion' = '1'),
    UNIQUE (id, note_id),
    UNIQUE (id, note_id, repetition_id),
    FOREIGN KEY (note_id, owner_id) REFERENCES notes(id, owner_id),
    FOREIGN KEY (blueprint_id, note_id) REFERENCES assessment_blueprints(id, note_id),
    FOREIGN KEY (repetition_id, note_id) REFERENCES repetitions(id, note_id) DEFERRABLE INITIALLY DEFERRED
);

ALTER TABLE repetitions ADD CONSTRAINT repetitions_session_fk
    FOREIGN KEY (session_id, note_id, id) REFERENCES review_sessions(id, note_id, repetition_id)
    DEFERRABLE INITIALLY DEFERRED;

CREATE UNIQUE INDEX review_one_open_per_note_idx ON review_sessions(note_id)
    WHERE status NOT IN ('COMPLETED','ABANDONED');

CREATE INDEX review_note_created_idx ON review_sessions(note_id, created_at DESC);
CREATE INDEX review_owner_created_idx ON review_sessions(owner_id, created_at DESC);
