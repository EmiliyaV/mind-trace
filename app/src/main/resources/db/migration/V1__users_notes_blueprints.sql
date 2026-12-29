CREATE TABLE users (
    id uuid PRIMARY KEY,
    email text NOT NULL UNIQUE CHECK (email = lower(email) AND length(email) BETWEEN 3 AND 254),
    created_at timestamptz NOT NULL,
    time_zone text NOT NULL
);

CREATE TABLE user_credentials (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    password_hash text NOT NULL CHECK (length(password_hash) > 0)
);

CREATE TABLE notes (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES users(id),
    current_version_id uuid NOT NULL,
    preparation_status text NOT NULL CHECK (preparation_status IN ('PENDING','PREPARING','READY','INSUFFICIENT','ANALYSIS_FAILED')),
    blueprint_id uuid,
    preparation_message text,
    preparation_attempt_id uuid,
    preparation_lease_until timestamptz,
    UNIQUE (id, owner_id),
    CHECK ((preparation_status = 'READY') = (blueprint_id IS NOT NULL)),
    CHECK ((preparation_status = 'PREPARING') = (preparation_attempt_id IS NOT NULL)),
    CHECK (preparation_lease_until IS NULL OR preparation_status = 'PREPARING')
);

CREATE INDEX notes_owner_idx ON notes(owner_id);

CREATE TABLE note_versions (
    id uuid PRIMARY KEY,
    note_id uuid NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
    version_number integer NOT NULL CHECK (version_number > 0),
    title text NOT NULL CHECK (length(btrim(title)) > 0),
    content text NOT NULL CHECK (length(btrim(content)) > 0),
    created_at timestamptz NOT NULL,
    UNIQUE (note_id, version_number),
    UNIQUE (id, note_id)
);

CREATE TABLE assessment_blueprints (
    id uuid PRIMARY KEY,
    note_id uuid NOT NULL,
    note_version_id uuid NOT NULL UNIQUE,
    topic text NOT NULL CHECK (length(btrim(topic)) > 0),
    aspects jsonb NOT NULL CHECK (jsonb_typeof(aspects) = 'array' AND jsonb_array_length(aspects) > 0),
    UNIQUE (id, note_id),
    UNIQUE (id, note_id, note_version_id),
    FOREIGN KEY (note_version_id, note_id) REFERENCES note_versions(id, note_id) ON DELETE CASCADE
);

CREATE INDEX blueprints_note_idx ON assessment_blueprints(note_id);

ALTER TABLE notes ADD CONSTRAINT notes_current_version_fk
    FOREIGN KEY (current_version_id, id) REFERENCES note_versions(id, note_id)
    DEFERRABLE INITIALLY DEFERRED;

ALTER TABLE notes ADD CONSTRAINT notes_current_blueprint_fk
    FOREIGN KEY (blueprint_id, id, current_version_id)
    REFERENCES assessment_blueprints(id, note_id, note_version_id)
    DEFERRABLE INITIALLY DEFERRED;
