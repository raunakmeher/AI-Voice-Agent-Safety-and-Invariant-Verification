CREATE TABLE processed_events (
    consumer_name VARCHAR(100) NOT NULL,
    event_id UUID NOT NULL,
    call_id UUID NOT NULL,
    sequence_number BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    deferral_count INTEGER NOT NULL DEFAULT 0,
    last_error VARCHAR(200),
    envelope JSONB NOT NULL,
    processed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (consumer_name, event_id),
    CONSTRAINT ck_processed_events_status CHECK (status IN (
        'PROCESSING', 'COMPLETED', 'FAILED', 'DEFERRED', 'EXHAUSTED'
    ))
);

CREATE INDEX idx_processed_events_call_sequence
    ON processed_events (consumer_name, call_id, sequence_number);

CREATE INDEX idx_processed_events_deferred
    ON processed_events (consumer_name, sequence_number)
    WHERE status = 'DEFERRED';

CREATE TABLE event_processing_log (
    log_id UUID PRIMARY KEY,
    consumer_name VARCHAR(100) NOT NULL,
    event_id UUID NOT NULL,
    call_id UUID NOT NULL,
    step VARCHAR(32) NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_event_processing_log_event
    ON event_processing_log (consumer_name, event_id, recorded_at);
