package com.vigilant.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.vigilant.support.PostgresIntegrationSupport;

class TranscriptionPersistenceTest extends PostgresIntegrationSupport {

	private static final String HASH_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
	private static final String HASH_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
	private static final Duration LEASE = Duration.ofSeconds(30);

	@Autowired
	private TranscriptionService transcriptionService;

	@Autowired
	private TranscriptionRepository repository;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Test
	void migrationCreatesTranscriptionTables() {
		assertThat(tableExists("transcription_jobs")).isTrue();
		assertThat(tableExists("transcript_segments")).isTrue();
		assertThat(constraintExists("uq_transcription_jobs_call_hash")).isTrue();
		assertThat(constraintExists("ck_transcription_jobs_status")).isTrue();
		assertThat(constraintExists("ck_transcript_segments_speaker")).isTrue();
		assertThat(constraintExists("ck_transcript_segments_event_pair")).isTrue();
	}

	@Test
	void createsAQueuedJob() {
		NewTranscriptionJob request = newJob(UUID.randomUUID(), HASH_A);
		TranscriptionJobCreateResult result = transcriptionService.createOrFind(request);

		assertThat(result.created()).isTrue();
		assertThat(result.job().jobId()).isEqualTo(request.jobId());
		assertThat(result.job().status()).isEqualTo(TranscriptionStatus.QUEUED);
		assertThat(result.job().mediaId()).isEqualTo(request.mediaId());
		assertThat(result.job().contentSha256()).isEqualTo(HASH_A);
		assertThat(result.job().failureCode()).isNull();
		assertThat(result.job().claimedAt()).isNull();
		assertThat(result.job().leaseUntil()).isNull();
		assertThat(transcriptionService.findById(request.jobId()).map(TranscriptionJob::status))
				.contains(TranscriptionStatus.QUEUED);
	}

	@Test
	void duplicateCallAndHashReturnsExistingJob() {
		UUID callId = UUID.randomUUID();
		NewTranscriptionJob first = newJob(callId, HASH_A);
		NewTranscriptionJob second = new NewTranscriptionJob(
				UUID.randomUUID(),
				callId,
				"cust-100",
				UUID.randomUUID(),
				HASH_A,
				2048L,
				"audio/wav",
				"small",
				"en");

		TranscriptionJobCreateResult created = transcriptionService.createOrFind(first);
		TranscriptionJobCreateResult duplicate = transcriptionService.createOrFind(second);

		assertThat(created.created()).isTrue();
		assertThat(duplicate.created()).isFalse();
		assertThat(duplicate.job().jobId()).isEqualTo(first.jobId());
		assertThat(duplicate.job().mediaId()).isEqualTo(first.mediaId());
		assertThat(countJobsForCall(callId)).isEqualTo(1);
	}

	@Test
	void sameHashOnADifferentCallIsAllowed() {
		UUID firstCall = UUID.randomUUID();
		UUID secondCall = UUID.randomUUID();
		TranscriptionJobCreateResult first = transcriptionService.createOrFind(newJob(firstCall, HASH_A));
		TranscriptionJobCreateResult second = transcriptionService.createOrFind(newJob(secondCall, HASH_A));

		assertThat(first.created()).isTrue();
		assertThat(second.created()).isTrue();
		assertThat(second.job().jobId()).isNotEqualTo(first.job().jobId());
		assertThat(countJobsForCall(firstCall)).isEqualTo(1);
		assertThat(countJobsForCall(secondCall)).isEqualTo(1);
	}

	@Test
	void insertsSegmentsInOrderAndAllowsNullSpeaker() {
		UUID jobId = transcriptionService.createOrFind(newJob(UUID.randomUUID(), HASH_A)).job().jobId();
		transcriptionService.insertSegments(List.of(
				segment(jobId, 1, 1000, 2000, "second", null, null, null),
				segment(jobId, 0, 0, 1000, "first", null, null, null)));

		List<TranscriptSegment> rows = transcriptionService.findSegments(jobId);
		assertThat(rows).extracting(TranscriptSegment::segmentIndex).containsExactly(0, 1);
		assertThat(rows).extracting(TranscriptSegment::text).containsExactly("first", "second");
		assertThat(rows).allSatisfy(row -> {
			assertThat(row.speaker()).isNull();
			assertThat(row.eventId()).isNull();
			assertThat(row.sequenceNumber()).isNull();
		});
	}

	@Test
	void acceptsCustomerAndAgentSpeakers() {
		UUID jobId = transcriptionService.createOrFind(newJob(UUID.randomUUID(), HASH_A)).job().jobId();
		transcriptionService.insertSegments(List.of(
				segment(jobId, 0, 0, 500, "hello", TranscriptSpeaker.CUSTOMER, null, null),
				segment(jobId, 1, 500, 1000, "reply", TranscriptSpeaker.AGENT, null, null)));

		assertThat(transcriptionService.findSegments(jobId))
				.extracting(TranscriptSegment::speaker)
				.containsExactly(TranscriptSpeaker.CUSTOMER, TranscriptSpeaker.AGENT);
	}

	@Test
	void rejectsInvalidSegmentConstraints() {
		UUID jobId = transcriptionService.createOrFind(newJob(UUID.randomUUID(), HASH_A)).job().jobId();

		assertThatThrownBy(() -> repository.insertSegment(
				segment(jobId, 0, -1, 100, "bad start", null, null, null)))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> repository.insertSegment(
				segment(jobId, 1, 100, 100, "equal end", null, null, null)))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> repository.insertSegment(
				new NewTranscriptSegment(
						UUID.randomUUID(), jobId, 2, 0, 100, "confidence",
						new BigDecimal("1.100"), null, null, null)))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcClient.sql("""
				INSERT INTO transcript_segments (
				    segment_id, job_id, segment_index, start_ms, end_ms, text, speaker
				) VALUES (
				    :segmentId, :jobId, 3, 0, 100, 'speaker', 'SYSTEM'
				)
				""")
				.param("segmentId", UUID.randomUUID())
				.param("jobId", jobId)
				.update())
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> repository.insertSegment(
				segment(jobId, 4, 0, 100, "event only", null, UUID.randomUUID(), null)))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> repository.insertSegment(
				segment(jobId, 5, 0, 100, "sequence only", null, null, 1L)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void claimsAQueuedJobAndSetsLease() {
		drainClaimableJobs();
		UUID jobId = transcriptionService.createOrFind(newJob(UUID.randomUUID(), HASH_A)).job().jobId();
		Instant before = Instant.now().minusSeconds(1);

		Optional<TranscriptionJob> claimed = transcriptionService.claimNext(LEASE);

		assertThat(claimed).isPresent();
		assertThat(claimed.get().jobId()).isEqualTo(jobId);
		assertThat(claimed.get().status()).isEqualTo(TranscriptionStatus.TRANSCRIBING);
		assertThat(claimed.get().claimedAt()).isAfter(before);
		assertThat(claimed.get().leaseUntil()).isAfter(claimed.get().claimedAt());
		assertThat(transcriptionService.claimNext(LEASE)).isEmpty();
	}

	@Test
	void concurrentClaimsReturnDisjointJobs() throws Exception {
		drainClaimableJobs();
		List<UUID> jobIds = new ArrayList<>();
		for (int index = 0; index < 4; index++) {
			String hash = String.format("%064x", index + 1);
			jobIds.add(transcriptionService.createOrFind(newJob(UUID.randomUUID(), hash)).job().jobId());
		}
		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch hold = new CountDownLatch(1);
		try {
			List<Future<List<UUID>>> futures = List.of(
					pool.submit(() -> claimBatch(transactionTemplate, ready, hold)),
					pool.submit(() -> claimBatch(transactionTemplate, ready, hold)));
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
	void expiredLeaseCanBeReclaimed() {
		drainClaimableJobs();
		UUID jobId = transcriptionService.createOrFind(newJob(UUID.randomUUID(), HASH_A)).job().jobId();
		assertThat(transcriptionService.claimNext(LEASE).map(TranscriptionJob::jobId)).contains(jobId);
		assertThat(transcriptionService.claimNext(LEASE)).isEmpty();

		jdbcClient.sql("""
				UPDATE transcription_jobs
				SET lease_until = :expired
				WHERE job_id = :jobId
				""")
				.param("jobId", jobId)
				.param("expired", OffsetDateTime.ofInstant(Instant.now().minusSeconds(5), ZoneOffset.UTC))
				.update();

		Optional<TranscriptionJob> reclaimed = transcriptionService.claimNext(LEASE);
		assertThat(reclaimed).isPresent();
		assertThat(reclaimed.get().jobId()).isEqualTo(jobId);
		assertThat(reclaimed.get().status()).isEqualTo(TranscriptionStatus.TRANSCRIBING);
		assertThat(reclaimed.get().leaseUntil()).isAfter(Instant.now());
	}

	@Test
	void rejectsNonPositiveByteSizeAndInvalidStatus() {
		assertThatThrownBy(() -> jdbcClient.sql("""
				INSERT INTO transcription_jobs (
				    job_id, call_id, customer_reference, media_id, content_sha256, byte_size,
				    media_type, status, model, language
				) VALUES (
				    :jobId, :callId, 'cust-100', :mediaId, :hash, 0, 'audio/wav', 'QUEUED', 'small', 'en'
				)
				""")
				.param("jobId", UUID.randomUUID())
				.param("callId", UUID.randomUUID())
				.param("mediaId", UUID.randomUUID())
				.param("hash", HASH_B)
				.update())
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcClient.sql("""
				INSERT INTO transcription_jobs (
				    job_id, call_id, customer_reference, media_id, content_sha256, byte_size,
				    media_type, status, model, language
				) VALUES (
				    :jobId, :callId, 'cust-100', :mediaId, :hash, 10, 'audio/wav', 'RUNNING', 'small', 'en'
				)
				""")
				.param("jobId", UUID.randomUUID())
				.param("callId", UUID.randomUUID())
				.param("mediaId", UUID.randomUUID())
				.param("hash", HASH_A)
				.update())
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	private List<UUID> claimBatch(
			TransactionTemplate transactionTemplate,
			CountDownLatch ready,
			CountDownLatch hold) {
		return transactionTemplate.execute(status -> {
			List<UUID> ids = jdbcClient.sql("""
					WITH claimed AS (
					    SELECT job_id
					    FROM transcription_jobs
					    WHERE status = 'QUEUED'
					    ORDER BY created_at
					    LIMIT 4
					    FOR UPDATE SKIP LOCKED
					)
					UPDATE transcription_jobs AS job
					SET status = 'TRANSCRIBING',
					    claimed_at = CURRENT_TIMESTAMP,
					    lease_until = CURRENT_TIMESTAMP + INTERVAL '30 seconds',
					    updated_at = CURRENT_TIMESTAMP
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

	private static NewTranscriptionJob newJob(UUID callId, String hash) {
		return new NewTranscriptionJob(
				UUID.randomUUID(),
				callId,
				"cust-100",
				UUID.randomUUID(),
				hash,
				1024L,
				"audio/wav",
				"small",
				"en");
	}

	private static NewTranscriptSegment segment(
			UUID jobId,
			int index,
			long startMs,
			long endMs,
			String text,
			TranscriptSpeaker speaker,
			UUID eventId,
			Long sequenceNumber) {
		return new NewTranscriptSegment(
				UUID.randomUUID(),
				jobId,
				index,
				startMs,
				endMs,
				text,
				new BigDecimal("0.850"),
				speaker,
				eventId,
				sequenceNumber);
	}

	private boolean tableExists(String table) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM information_schema.tables
				WHERE table_schema = 'public' AND table_name = :table
				""")
				.param("table", table)
				.query(Long.class)
				.single();
		return count != null && count == 1L;
	}

	private boolean constraintExists(String name) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM pg_constraint
				WHERE conname = :name
				""")
				.param("name", name)
				.query(Long.class)
				.single();
		return count != null && count == 1L;
	}

	private long countJobsForCall(UUID callId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM transcription_jobs WHERE call_id = :callId")
				.param("callId", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private void drainClaimableJobs() {
		jdbcClient.sql("""
				UPDATE transcription_jobs
				SET status = 'FAILED',
				    failure_code = 'TEST_DRAIN',
				    updated_at = CURRENT_TIMESTAMP,
				    lease_until = NULL
				WHERE status IN ('QUEUED', 'TRANSCRIBING')
				""")
				.update();
	}

}

