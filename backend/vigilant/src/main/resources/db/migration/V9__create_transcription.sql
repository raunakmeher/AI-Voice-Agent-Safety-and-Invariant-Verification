CREATE TABLE transcription_jobs (
    job_id UUID PRIMARY KEY,
    call_id UUID NOT NULL,
    customer_reference VARCHAR(100) NOT NULL,
    media_id UUID NOT NULL,
    content_sha256 CHAR(64) NOT NULL,
    byte_size BIGINT NOT NULL,
    media_type VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL,
    failure_code VARCHAR(64),
    model VARCHAR(100) NOT NULL,
    language VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claimed_at TIMESTAMPTZ,
    lease_until TIMESTAMPTZ,
    CONSTRAINT uq_transcription_jobs_call_hash UNIQUE (call_id, content_sha256),
    CONSTRAINT uq_transcription_jobs_media UNIQUE (media_id),
    CONSTRAINT ck_transcription_jobs_byte_size CHECK (byte_size > 0),
    CONSTRAINT ck_transcription_jobs_status CHECK (status IN (
        'QUEUED', 'TRANSCRIBING', 'TRANSCRIBED', 'COMMITTED', 'FAILED'
    )),
    CONSTRAINT ck_transcription_jobs_sha256 CHECK (content_sha256 ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_transcription_jobs_dispatch
    ON transcription_jobs (created_at)
    WHERE status IN ('QUEUED', 'TRANSCRIBING');

CREATE INDEX idx_transcription_jobs_call
    ON transcription_jobs (call_id);

CREATE TABLE transcript_segments (
    segment_id UUID PRIMARY KEY,
    job_id UUID NOT NULL REFERENCES transcription_jobs (job_id),
    segment_index INTEGER NOT NULL,
    start_ms BIGINT NOT NULL,
    end_ms BIGINT NOT NULL,
    text VARCHAR(8000) NOT NULL,
    confidence NUMERIC(4, 3),
    speaker VARCHAR(20),
    event_id UUID,
    sequence_number BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_transcript_segments_job_index UNIQUE (job_id, segment_index),
    CONSTRAINT ck_transcript_segments_start CHECK (start_ms >= 0),
    CONSTRAINT ck_transcript_segments_end CHECK (end_ms > start_ms),
    CONSTRAINT ck_transcript_segments_confidence CHECK (
        confidence IS NULL OR (confidence >= 0 AND confidence <= 1)
    ),
    CONSTRAINT ck_transcript_segments_speaker CHECK (
        speaker IS NULL OR speaker IN ('CUSTOMER', 'AGENT')
    ),
    CONSTRAINT ck_transcript_segments_event_pair CHECK (
        (event_id IS NULL AND sequence_number IS NULL)
        OR (event_id IS NOT NULL AND sequence_number IS NOT NULL)
    ),
    CONSTRAINT ck_transcript_segments_sequence CHECK (
        sequence_number IS NULL OR sequence_number >= 0
    ),
    CONSTRAINT ck_transcript_segments_text CHECK (char_length(text) > 0)
);

CREATE INDEX idx_transcript_segments_job
    ON transcript_segments (job_id, segment_index);
