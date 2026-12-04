CREATE TABLE tool_executions (
    execution_id UUID PRIMARY KEY,
    call_id UUID NOT NULL,
    action_id UUID NOT NULL,
    tool_name VARCHAR(100) NOT NULL,
    arguments JSONB NOT NULL,
    customer_reference VARCHAR(100),
    state VARCHAR(32) NOT NULL,
    reason VARCHAR(50) NOT NULL,
    required_scopes JSONB NOT NULL,
    missing_scopes JSONB NOT NULL,
    sequence_watermark BIGINT NOT NULL,
    result_ref VARCHAR(128),
    outcome_code VARCHAR(64),
    evidence_event_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    CONSTRAINT ck_tool_executions_state CHECK (state IN (
        'EXECUTING', 'SUCCEEDED', 'FAILED', 'OUTCOME_UNKNOWN', 'DENIED'
    ))
);

CREATE UNIQUE INDEX uq_tool_executions_call_action_active
    ON tool_executions (call_id, action_id)
    WHERE state <> 'DENIED';

CREATE INDEX idx_tool_executions_call_created
    ON tool_executions (call_id, created_at);
