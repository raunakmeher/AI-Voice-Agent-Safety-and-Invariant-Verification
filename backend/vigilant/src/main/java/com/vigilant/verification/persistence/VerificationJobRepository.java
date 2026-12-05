package com.vigilant.verification.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class VerificationJobRepository {

	private final JdbcClient jdbcClient;

	public VerificationJobRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public void enqueue(UUID callId, long sequenceWatermark) {
		jdbcClient.sql("""
				INSERT INTO verification_jobs (job_id, call_id, sequence_watermark, status)
				VALUES (:jobId, :callId, :sequenceWatermark, 'PENDING')
				ON CONFLICT (call_id, sequence_watermark) DO NOTHING
				""")
				.param("jobId", UUID.randomUUID())
				.param("callId", callId)
				.param("sequenceWatermark", sequenceWatermark)
				.update();
	}

	public List<VerificationJob> claim(int batchSize, Instant staleBefore) {
		return jdbcClient.sql("""
				WITH claimed AS (
				    SELECT job_id
				    FROM verification_jobs
				    WHERE status IN ('PENDING', 'FAILED')
				       OR (status = 'RUNNING' AND last_attempt_at < :staleBefore)
				    ORDER BY created_at
				    LIMIT :batchSize
				    FOR UPDATE SKIP LOCKED
				)
				UPDATE verification_jobs AS job
				SET status = 'RUNNING',
				    attempt_count = attempt_count + 1,
				    last_attempt_at = CURRENT_TIMESTAMP,
				    last_error = NULL
				FROM claimed
				WHERE job.job_id = claimed.job_id
				RETURNING job.job_id, job.call_id, job.sequence_watermark, job.attempt_count
				""")
				.param("staleBefore", staleBefore.atOffset(ZoneOffset.UTC))
				.param("batchSize", batchSize)
				.query((resultSet, row) -> new VerificationJob(
						resultSet.getObject("job_id", UUID.class),
						resultSet.getObject("call_id", UUID.class),
						resultSet.getLong("sequence_watermark"),
						resultSet.getInt("attempt_count")))
				.list();
	}

	public void complete(UUID jobId, UUID runId) {
		jdbcClient.sql("""
				UPDATE verification_jobs
				SET status = 'COMPLETED', run_id = :runId, last_error = NULL
				WHERE job_id = :jobId
				""")
				.param("jobId", jobId)
				.param("runId", runId)
				.update();
	}

	public void fail(UUID jobId, String error) {
		String safe = error == null ? "FAILURE" : error;
		if (safe.length() > 200) {
			safe = safe.substring(0, 200);
		}
		jdbcClient.sql("""
				UPDATE verification_jobs
				SET status = 'FAILED', last_error = :error
				WHERE job_id = :jobId
				""")
				.param("jobId", jobId)
				.param("error", safe)
				.update();
	}

	public long countOpen() {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*)
				FROM verification_jobs
				WHERE status IN ('PENDING', 'RUNNING', 'FAILED')
				""")
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	public long countForCall(UUID callId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM verification_jobs WHERE call_id = :callId")
				.param("callId", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

}
