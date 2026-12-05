package com.vigilant.reliability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.vigilant.support.PostgresIntegrationSupport;
import com.vigilant.verification.model.TriggerSource;
import com.vigilant.verification.orchestration.VerificationOrchestrator;
import com.vigilant.verification.persistence.VerificationJobRepository;
import com.vigilant.verification.schedule.VerificationWorker;

class VerificationJobReliabilityTest extends PostgresIntegrationSupport {

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private VerificationJobRepository jobs;

	@Autowired
	private VerificationWorker worker;

	@Autowired
	private VerificationOrchestrator orchestrator;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Test
	void concurrentWorkersClaimDisjointJobs() throws Exception {
		List<UUID> jobIds = new ArrayList<>();
		for (int index = 0; index < 4; index++) {
			UUID jobId = UUID.randomUUID();
			jobIds.add(jobId);
			jdbcClient.sql("""
					INSERT INTO verification_jobs (job_id, call_id, sequence_watermark, status)
					VALUES (:jobId, :callId, -5, 'PENDING')
					""")
					.param("jobId", jobId)
					.param("callId", UUID.randomUUID())
					.update();
		}
		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch hold = new CountDownLatch(1);
		try {
			List<Future<List<UUID>>> futures = List.of(
					pool.submit(() -> claim(transactionTemplate, ready, hold)),
					pool.submit(() -> claim(transactionTemplate, ready, hold)));
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			hold.countDown();
			List<UUID> first = futures.get(0).get(10, TimeUnit.SECONDS);
			List<UUID> second = futures.get(1).get(10, TimeUnit.SECONDS);
			assertThat(second).allSatisfy(id -> assertThat(first).doesNotContain(id));
			List<UUID> claimed = new ArrayList<>(first);
			claimed.addAll(second);
			assertThat(claimed).containsExactlyInAnyOrderElementsOf(jobIds);
		}
		finally {
			hold.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	void staleRunningJobWithoutARunIsRetriedOnce() {
		UUID callId = UUID.randomUUID();
		UUID jobId = UUID.randomUUID();
		insertRunning(jobId, callId, 0);

		finish(jobId);

		assertThat(jobStatus(jobId)).isEqualTo("COMPLETED");
		assertThat(automaticRuns(callId, 0)).isEqualTo(1);
		assertThat(auditStatus(callId)).isEqualTo("INCOMPLETE");
	}

	@Test
	void crashAfterTheRunCommitsDoesNotCreateASecondFinalRun() {
		UUID callId = UUID.randomUUID();
		var run = orchestrator.verify(callId, TriggerSource.AUTOMATIC, 3L);
		UUID jobId = UUID.randomUUID();
		insertRunning(jobId, callId, 3L);

		finish(jobId);

		assertThat(automaticRuns(callId, 3L)).isEqualTo(1);
		assertThat(jobStatus(jobId)).isEqualTo("COMPLETED");
		assertThat(runId(jobId)).isEqualTo(run.runId());
		assertThat(auditStatus(callId)).isNotEqualTo("COMPLIANT");
	}

	@Test
	void repeatedAutomaticTriggerKeepsOneRunAndHistory() {
		UUID callId = UUID.randomUUID();
		jobs.enqueue(callId, 4L);
		jobs.enqueue(callId, 4L);
		assertThat(countJobs(callId)).isEqualTo(1);

		UUID jobId = jdbcClient.sql("SELECT job_id FROM verification_jobs WHERE call_id = :id")
				.param("id", callId)
				.query(UUID.class)
				.single();
		finish(jobId);
		finish(jobId);
		orchestrator.verify(callId, TriggerSource.EXPLICIT, null);

		assertThat(automaticRuns(callId, 4L)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM verification_runs WHERE call_id = :id", callId)).isEqualTo(2);
		assertThat(count("SELECT COUNT(*) FROM call_events WHERE call_id = :id", callId)).isZero();
	}

	private void finish(UUID jobId) {
		for (int attempt = 0; attempt < 40 && !"COMPLETED".equals(optionalStatus(jobId)); attempt++) {
			worker.runOnce();
		}
	}

	private String optionalStatus(UUID jobId) {
		return jdbcClient.sql("SELECT status FROM verification_jobs WHERE job_id = :id")
				.param("id", jobId)
				.query(String.class)
				.optional()
				.orElse("");
	}

	private List<UUID> claim(TransactionTemplate transactionTemplate, CountDownLatch ready, CountDownLatch hold) {
		return transactionTemplate.execute(status -> {
			List<UUID> ids = jdbcClient.sql("""
					WITH claimed AS (
					    SELECT job_id
					    FROM verification_jobs
					    WHERE status = 'PENDING'
					      AND sequence_watermark = -5
					    ORDER BY created_at
					    LIMIT 4
					    FOR UPDATE SKIP LOCKED
					)
					UPDATE verification_jobs AS job
					SET status = 'RUNNING',
					    attempt_count = attempt_count + 1,
					    last_attempt_at = CURRENT_TIMESTAMP
					FROM claimed
					WHERE job.job_id = claimed.job_id
					RETURNING job.job_id
					""")
					.query(UUID.class)
					.list();
			ready.countDown();
			try {
				assertThat(hold.await(10, TimeUnit.SECONDS)).isTrue();
			}
			catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(exception);
			}
			return ids;
		});
	}

	private void insertRunning(UUID jobId, UUID callId, long watermark) {
		jdbcClient.sql("""
				INSERT INTO verification_jobs (
				    job_id, call_id, sequence_watermark, status, attempt_count, last_attempt_at
				) VALUES (
				    :jobId, :callId, :watermark, 'RUNNING', 1, TIMESTAMP '2020-01-01 00:00:00+00'
				)
				""")
				.param("jobId", jobId)
				.param("callId", callId)
				.param("watermark", watermark)
				.update();
	}

	private String jobStatus(UUID jobId) {
		return jdbcClient.sql("SELECT status FROM verification_jobs WHERE job_id = :id")
				.param("id", jobId)
				.query(String.class)
				.single();
	}

	private UUID runId(UUID jobId) {
		return jdbcClient.sql("SELECT run_id FROM verification_jobs WHERE job_id = :id")
				.param("id", jobId)
				.query(UUID.class)
				.single();
	}

	private long automaticRuns(UUID callId, long watermark) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM verification_runs
				WHERE call_id = :callId AND sequence_watermark = :watermark AND trigger_source = 'AUTOMATIC'
				""")
				.param("callId", callId)
				.param("watermark", watermark)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private String auditStatus(UUID callId) {
		return jdbcClient.sql("""
				SELECT audit_status FROM verification_runs
				WHERE call_id = :callId
				ORDER BY completed_at DESC
				LIMIT 1
				""")
				.param("callId", callId)
				.query(String.class)
				.single();
	}

	private long countJobs(UUID callId) {
		return count("SELECT COUNT(*) FROM verification_jobs WHERE call_id = :id", callId);
	}

	private long count(String sql, UUID id) {
		Long count = jdbcClient.sql(sql).param("id", id).query(Long.class).single();
		return count == null ? 0L : count;
	}

}
