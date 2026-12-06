ALTER TABLE transcription_jobs
    ALTER COLUMN model DROP NOT NULL,
    ALTER COLUMN language DROP NOT NULL,
    ADD COLUMN provider VARCHAR(100),
    ADD COLUMN language_probability NUMERIC(5, 4),
    ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN commit_started_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_transcription_language_probability CHECK (
        language_probability IS NULL OR (language_probability >= 0 AND language_probability <= 1)
    ),
    ADD CONSTRAINT ck_transcription_attempt_count CHECK (attempt_count >= 0);

CREATE TABLE transcription_commit_events (
    job_id UUID NOT NULL REFERENCES transcription_jobs (job_id),
    event_position INTEGER NOT NULL,
    event_id UUID NOT NULL UNIQUE,
    sequence_number BIGINT NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ,
    PRIMARY KEY (job_id, event_position),
    CONSTRAINT ck_transcription_commit_position CHECK (event_position >= 0),
    CONSTRAINT ck_transcription_commit_sequence CHECK (sequence_number >= 0)
);
