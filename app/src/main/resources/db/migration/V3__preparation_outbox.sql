CREATE TABLE preparation_outbox (
    attempt_id uuid PRIMARY KEY,
    note_id uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
    version_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (version_id, note_id) REFERENCES note_versions(id, note_id) ON DELETE CASCADE
);

CREATE INDEX preparation_outbox_order ON preparation_outbox (created_at, attempt_id);
CREATE INDEX preparation_outbox_note ON preparation_outbox (note_id);
