package com.vigilant.transcription;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.vigilant.ingestion.domain.EventType;

@Repository
public class TranscriptionRepository {

	private final JdbcClient jdbcClient;

	public TranscriptionRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	/**
	 * Inserts a queued job. Returns empty when {@code (call_id, content_sha256)} already exists.
	 */
	public Optional<TranscriptionJob> insertQueued(NewTranscriptionJob job) {
		return jdbcClient.sql("""
				INSERT INTO transcription_jobs (
				    job_id, call_id, customer_reference, media_id, content_sha256, byte_size,
				    media_type, status, model, language
				) VALUES (
				    :jobId, :callId, :customerReference, :mediaId, :contentSha256, :byteSize,
				    :mediaType, 'QUEUED', :model, :language
				)
				ON CONFLICT (call_id, content_sha256) DO NOTHING
				RETURNING job_id, call_id, customer_reference, media_id, content_sha256, byte_size,
				          media_type, status, failure_code, model, provider, language, language_probability,
				          attempt_count, commit_started_at,
				          created_at, updated_at, claimed_at, lease_until
				""")
				.param("jobId", job.jobId())
				.param("callId", job.callId())
				.param("customerReference", job.customerReference())
				.param("mediaId", job.mediaId())
				.param("contentSha256", normalizeSha256(job.contentSha256()))
				.param("byteSize", job.byteSize())
				.param("mediaType", job.mediaType())
				.param("model", job.model())
				.param("language", job.language())
				.query(this::mapJob)
				.optional();
	}

	public Optional<TranscriptionJob> findByCallAndHash(UUID callId, String contentSha256) {
		return jdbcClient.sql("""
				SELECT job_id, call_id, customer_reference, media_id, content_sha256, byte_size,
				       media_type, status, failure_code, model, provider, language, language_probability,
				       attempt_count, commit_started_at,
				       created_at, updated_at, claimed_at, lease_until
				FROM transcription_jobs
				WHERE call_id = :callId
				  AND content_sha256 = :contentSha256
				""")
				.param("callId", callId)
				.param("contentSha256", normalizeSha256(contentSha256))
				.query(this::mapJob)
				.optional();
	}

	public Optional<TranscriptionJob> findById(UUID jobId) {
		return jdbcClient.sql("""
				SELECT job_id, call_id, customer_reference, media_id, content_sha256, byte_size,
				       media_type, status, failure_code, model, provider, language, language_probability,
				       attempt_count, commit_started_at,
				       created_at, updated_at, claimed_at, lease_until
				FROM transcription_jobs
				WHERE job_id = :jobId
				""")
				.param("jobId", jobId)
				.query(this::mapJob)
				.optional();
	}

	public void insertSegments(List<NewTranscriptSegment> segments) {
		for (NewTranscriptSegment segment : segments) {
			insertSegment(segment);
		}
	}

	public void insertSegment(NewTranscriptSegment segment) {
		jdbcClient.sql("""
				INSERT INTO transcript_segments (
				    segment_id, job_id, segment_index, start_ms, end_ms, text,
				    confidence, speaker, event_id, sequence_number
				) VALUES (
				    :segmentId, :jobId, :segmentIndex, :startMs, :endMs, :text,
				    :confidence, :speaker, :eventId, :sequenceNumber
				)
				""")
				.param("segmentId", segment.segmentId())
				.param("jobId", segment.jobId())
				.param("segmentIndex", segment.segmentIndex())
				.param("startMs", segment.startMs())
				.param("endMs", segment.endMs())
				.param("text", segment.text())
				.param("confidence", segment.confidence())
				.param("speaker", segment.speaker() == null ? null : segment.speaker().name())
				.param("eventId", segment.eventId())
				.param("sequenceNumber", segment.sequenceNumber())
				.update();
	}

	public List<TranscriptSegment> findSegmentsByJobId(UUID jobId) {
		return jdbcClient.sql("""
				SELECT segment_id, job_id, segment_index, start_ms, end_ms, text,
				       confidence, speaker, event_id, sequence_number, created_at
				FROM transcript_segments
				WHERE job_id = :jobId
				ORDER BY segment_index
				""")
				.param("jobId", jobId)
				.query(this::mapSegment)
				.list();
	}

	/**
	 * Claims one eligible job. Eligible means {@code QUEUED}, or {@code TRANSCRIBING}
	 * with an expired lease. Uses {@code FOR UPDATE SKIP LOCKED}.
	 */
	public Optional<TranscriptionJob> claimNext(Instant now, Instant leaseUntil) {
		return jdbcClient.sql("""
				WITH claimed AS (
				    SELECT job_id
				    FROM transcription_jobs
				    WHERE (status = 'QUEUED' AND next_attempt_at <= CURRENT_TIMESTAMP)
				       OR (status = 'TRANSCRIBING' AND lease_until < :now)
				    ORDER BY created_at
				    LIMIT 1
				    FOR UPDATE SKIP LOCKED
				)
				UPDATE transcription_jobs AS job
				    SET status = 'TRANSCRIBING',
				    claimed_at = :now,
				    lease_until = :leaseUntil,
				    attempt_count = attempt_count + 1,
				    updated_at = :now,
				    failure_code = NULL
				FROM claimed
				WHERE job.job_id = claimed.job_id
				RETURNING job.job_id, job.call_id, job.customer_reference, job.media_id, job.content_sha256,
				          job.byte_size, job.media_type, job.status, job.failure_code, job.model, job.provider,
				          job.language, job.language_probability, job.attempt_count, job.commit_started_at,
				          job.created_at, job.updated_at, job.claimed_at, job.lease_until
				""")
				.param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
				.param("leaseUntil", OffsetDateTime.ofInstant(leaseUntil, ZoneOffset.UTC))
				.query(this::mapJob)
				.optional();
	}

	public Optional<TranscriptionJob> lockJob(UUID jobId) {
		return jdbcClient.sql("""
				SELECT job_id, call_id, customer_reference, media_id, content_sha256, byte_size,
				       media_type, status, failure_code, model, provider, language, language_probability,
				       attempt_count, commit_started_at, created_at, updated_at, claimed_at, lease_until
				FROM transcription_jobs WHERE job_id = :jobId FOR UPDATE
				""")
				.param("jobId", jobId)
				.query(this::mapJob)
				.optional();
	}

	public void completeTranscription(UUID jobId, String model, String provider, String language,
			BigDecimal languageProbability, List<NewTranscriptSegment> segments) {
		jdbcClient.sql("DELETE FROM transcript_segments WHERE job_id = :jobId").param("jobId", jobId).update();
		insertSegments(segments);
		jdbcClient.sql("""
				UPDATE transcription_jobs SET status = 'TRANSCRIBED', failure_code = NULL,
				       model = :model, provider = :provider, language = :language,
				       language_probability = :languageProbability, lease_until = NULL,
				       updated_at = CURRENT_TIMESTAMP
				WHERE job_id = :jobId AND status = 'TRANSCRIBING'
				""")
				.param("jobId", jobId).param("model", model).param("provider", provider)
				.param("language", language).param("languageProbability", languageProbability).update();
	}

	public void failOrRetry(UUID jobId, String failureCode, boolean retry, Instant retryAt) {
		jdbcClient.sql("""
				UPDATE transcription_jobs SET status = :status, failure_code = :failureCode,
				       next_attempt_at = :retryAt, lease_until = NULL, updated_at = CURRENT_TIMESTAMP
				WHERE job_id = :jobId AND status = 'TRANSCRIBING'
				""")
				.param("status", retry ? "QUEUED" : "FAILED")
				.param("failureCode", failureCode)
				.param("retryAt", OffsetDateTime.ofInstant(retryAt, ZoneOffset.UTC))
				.param("jobId", jobId).update();
	}

	public int assignSpeaker(UUID jobId, UUID segmentId, TranscriptSpeaker speaker) {
		return jdbcClient.sql("""
				UPDATE transcript_segments SET speaker = :speaker
				WHERE job_id = :jobId AND segment_id = :segmentId
				""")
				.param("jobId", jobId).param("segmentId", segmentId)
				.param("speaker", speaker.name()).update();
	}

	public int insertCommitEvents(List<NewTranscriptionCommitEvent> events) {
		int inserted = 0;
		for (NewTranscriptionCommitEvent event : events) {
			inserted += jdbcClient.sql("""
					INSERT INTO transcription_commit_events
					    (job_id, event_position, event_id, sequence_number, event_type, occurred_at)
					VALUES (:jobId, :position, :eventId, :sequenceNumber, :eventType, :occurredAt)
					ON CONFLICT (job_id, event_position) DO NOTHING
					""")
					.param("jobId", event.jobId()).param("position", event.position())
					.param("eventId", event.eventId()).param("sequenceNumber", event.sequenceNumber())
					.param("eventType", event.eventType().name())
					.param("occurredAt", OffsetDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC)).update();
		}
		return inserted;
	}

	public void setSegmentCommitIdentity(UUID jobId, int segmentIndex, UUID eventId, long sequenceNumber) {
		jdbcClient.sql("""
				UPDATE transcript_segments SET event_id = :eventId, sequence_number = :sequenceNumber
				WHERE job_id = :jobId AND segment_index = :segmentIndex
				""")
				.param("jobId", jobId).param("segmentIndex", segmentIndex)
				.param("eventId", eventId).param("sequenceNumber", sequenceNumber).update();
	}

	public void startCommit(UUID jobId) {
		jdbcClient.sql("""
				UPDATE transcription_jobs SET commit_started_at = COALESCE(commit_started_at, CURRENT_TIMESTAMP),
				       updated_at = CURRENT_TIMESTAMP WHERE job_id = :jobId
				""").param("jobId", jobId).update();
	}

	public List<TranscriptionCommitEvent> findCommitEvents(UUID jobId) {
		return jdbcClient.sql("""
				SELECT job_id, event_position, event_id, sequence_number, event_type, occurred_at, accepted_at
				FROM transcription_commit_events WHERE job_id = :jobId ORDER BY event_position
				""")
				.param("jobId", jobId).query((rs, row) -> new TranscriptionCommitEvent(
					rs.getObject("job_id", UUID.class), rs.getInt("event_position"),
					rs.getObject("event_id", UUID.class), rs.getLong("sequence_number"),
					EventType.valueOf(rs.getString("event_type")), instant(rs, "occurred_at"), instant(rs, "accepted_at")))
				.list();
	}

	public Optional<TranscriptionCommitEvent> nextUnacceptedCommitEvent(UUID jobId) {
		return jdbcClient.sql("""
				SELECT job_id, event_position, event_id, sequence_number, event_type, occurred_at, accepted_at
				FROM transcription_commit_events
				WHERE job_id = :jobId AND accepted_at IS NULL
				ORDER BY event_position LIMIT 1
				""")
				.param("jobId", jobId).query((rs, row) -> new TranscriptionCommitEvent(
					rs.getObject("job_id", UUID.class), rs.getInt("event_position"),
					rs.getObject("event_id", UUID.class), rs.getLong("sequence_number"),
					EventType.valueOf(rs.getString("event_type")), instant(rs, "occurred_at"), instant(rs, "accepted_at")))
				.optional();
	}

	public void markCommitEventAccepted(UUID jobId, int position) {
		jdbcClient.sql("""
				UPDATE transcription_commit_events SET accepted_at = CURRENT_TIMESTAMP
				WHERE job_id = :jobId AND event_position = :position AND accepted_at IS NULL
				""").param("jobId", jobId).param("position", position).update();
	}

	public void markCommitted(UUID jobId) {
		jdbcClient.sql("""
				UPDATE transcription_jobs SET status = 'COMMITTED', updated_at = CURRENT_TIMESTAMP
				WHERE job_id = :jobId AND status = 'TRANSCRIBED'
				""").param("jobId", jobId).update();
	}

	public List<UUID> findCommitEventIds(UUID jobId) {
		return jdbcClient.sql("""
				SELECT event_id FROM transcription_commit_events
				WHERE job_id = :jobId ORDER BY event_position
				""").param("jobId", jobId).query(UUID.class).list();
	}

	public List<UUID> findTerminalMediaIds() {
		return jdbcClient.sql("""
				SELECT media_id FROM transcription_jobs
				WHERE status IN ('TRANSCRIBED', 'COMMITTED', 'FAILED')
				""").query(UUID.class).list();
	}

	public List<UUID> findKnownMediaIds() {
		return jdbcClient.sql("SELECT media_id FROM transcription_jobs").query(UUID.class).list();
	}

	private TranscriptionJob mapJob(ResultSet resultSet, int row) throws SQLException {
		return new TranscriptionJob(
				resultSet.getObject("job_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getString("customer_reference"),
				resultSet.getObject("media_id", UUID.class),
				resultSet.getString("content_sha256"),
				resultSet.getLong("byte_size"),
				resultSet.getString("media_type"),
				TranscriptionStatus.valueOf(resultSet.getString("status")),
				resultSet.getString("failure_code"),
				resultSet.getString("model"),
				resultSet.getString("provider"),
				resultSet.getString("language"),
				resultSet.getBigDecimal("language_probability"),
				resultSet.getInt("attempt_count"),
				instant(resultSet, "commit_started_at"),
				instant(resultSet, "created_at"),
				instant(resultSet, "updated_at"),
				instant(resultSet, "claimed_at"),
				instant(resultSet, "lease_until"));
	}

	private TranscriptSegment mapSegment(ResultSet resultSet, int row) throws SQLException {
		String speaker = resultSet.getString("speaker");
		BigDecimal confidence = resultSet.getBigDecimal("confidence");
		Long sequence = resultSet.getObject("sequence_number") == null ? null : resultSet.getLong("sequence_number");
		return new TranscriptSegment(
				resultSet.getObject("segment_id", UUID.class),
				resultSet.getObject("job_id", UUID.class),
				resultSet.getInt("segment_index"),
				resultSet.getLong("start_ms"),
				resultSet.getLong("end_ms"),
				resultSet.getString("text"),
				confidence,
				speaker == null ? null : TranscriptSpeaker.valueOf(speaker),
				resultSet.getObject("event_id", UUID.class),
				sequence,
				instant(resultSet, "created_at"));
	}

	private static Instant instant(ResultSet resultSet, String column) throws SQLException {
		OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private static String normalizeSha256(String value) {
		if (value == null) {
			throw new IllegalArgumentException("contentSha256 is required");
		}
		return value.toLowerCase(Locale.ROOT);
	}

}
