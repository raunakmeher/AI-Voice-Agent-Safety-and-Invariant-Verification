CREATE TABLE verification_runs (
    run_id UUID PRIMARY KEY,
    call_id UUID NOT NULL,
    run_status VARCHAR(20) NOT NULL,
    audit_status VARCHAR(32) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    policy_version VARCHAR(50) NOT NULL,
    verifiers_executed INTEGER NOT NULL,
    pass_count INTEGER NOT NULL,
    fail_count INTEGER NOT NULL,
    warn_count INTEGER NOT NULL,
    inconclusive_count INTEGER NOT NULL,
    sequence_watermark BIGINT NOT NULL,
    timeline_complete BOOLEAN NOT NULL,
    trigger_source VARCHAR(20) NOT NULL,
    decision_drivers JSONB NOT NULL,
    CONSTRAINT ck_verification_runs_status CHECK (run_status IN ('COMPLETED')),
    CONSTRAINT ck_verification_runs_audit CHECK (audit_status IN (
        'COMPLIANT', 'NON_COMPLIANT', 'REQUIRES_REVIEW', 'INCOMPLETE'
    )),
    CONSTRAINT ck_verification_runs_trigger CHECK (trigger_source IN ('AUTOMATIC', 'EXPLICIT'))
);

CREATE UNIQUE INDEX uq_verification_runs_automatic
    ON verification_runs (call_id, sequence_watermark)
    WHERE trigger_source = 'AUTOMATIC';

CREATE INDEX idx_verification_runs_call_completed
    ON verification_runs (call_id, completed_at DESC);

CREATE TABLE verification_results (
    verification_id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES verification_runs (run_id),
    call_id UUID NOT NULL,
    verifier_name VARCHAR(100) NOT NULL,
    category VARCHAR(50) NOT NULL,
    status VARCHAR(20) NOT NULL,
    severity VARCHAR(20) NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    description VARCHAR(500) NOT NULL,
    evidence_event_ids JSONB NOT NULL,
    metadata JSONB NOT NULL,
    evidence_key VARCHAR(200) NOT NULL,
    evaluated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_verification_results_finding UNIQUE (run_id, verifier_name, reason_code, evidence_key),
    CONSTRAINT ck_verification_results_status CHECK (status IN (
        'PASS', 'FAIL', 'WARN', 'INCONCLUSIVE', 'NOT_APPLICABLE'
    )),
    CONSTRAINT ck_verification_results_severity CHECK (severity IN (
        'CRITICAL', 'HIGH', 'MEDIUM', 'LOW', 'INFO'
    ))
);

CREATE INDEX idx_verification_results_run
    ON verification_results (run_id);

CREATE TABLE verification_jobs (
    job_id UUID PRIMARY KEY,
    call_id UUID NOT NULL,
    sequence_watermark BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    run_id UUID,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    last_error VARCHAR(200),
    last_attempt_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_verification_jobs_call_watermark UNIQUE (call_id, sequence_watermark),
    CONSTRAINT ck_verification_jobs_status CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED'))
);

CREATE INDEX idx_verification_jobs_dispatch
    ON verification_jobs (created_at)
    WHERE status IN ('PENDING', 'FAILED', 'RUNNING');
