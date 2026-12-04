CREATE TABLE safety_decisions (
    decision_id UUID PRIMARY KEY,
    call_id UUID NOT NULL,
    action_id UUID NOT NULL,
    tool_name VARCHAR(100) NOT NULL,
    outcome VARCHAR(50) NOT NULL,
    reason VARCHAR(50) NOT NULL,
    required_scopes JSONB NOT NULL,
    missing_scopes JSONB NOT NULL,
    sequence_watermark BIGINT NOT NULL,
    decided_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_safety_decisions_call_decided
    ON safety_decisions (call_id, decided_at);

CREATE INDEX idx_safety_decisions_call_action_decided
    ON safety_decisions (call_id, action_id, decided_at);
