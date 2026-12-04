CREATE TABLE call_events (
    event_id UUID PRIMARY KEY,
    call_id UUID NOT NULL,
    customer_reference VARCHAR(100) NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    sequence_number BIGINT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    payload JSONB NOT NULL DEFAULT '{}'::jsonb,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_call_events_call_id
    ON call_events(call_id);

CREATE INDEX idx_call_events_customer
    ON call_events(customer_reference);

CREATE INDEX idx_call_events_received_at
    ON call_events(received_at);

CREATE INDEX idx_call_events_type_received
    ON call_events(event_type, received_at);