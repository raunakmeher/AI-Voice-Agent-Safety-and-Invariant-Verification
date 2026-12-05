package com.vigilant.messaging;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EventProcessingRepository {

	private final JdbcClient jdbcClient;

	public EventProcessingRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public Optional<ProcessedEventRow> lock(String consumerName, UUID eventId) {
		return jdbcClient.sql("""
				SELECT consumer_name, event_id, call_id, sequence_number, status,
				       attempt_count, deferral_count, CAST(envelope AS text) AS envelope_text
				FROM processed_events
				WHERE consumer_name = :consumerName
				  AND event_id = :eventId
				FOR UPDATE
				""")
				.param("consumerName", consumerName)
				.param("eventId", eventId)
				.query(this::mapRow)
				.optional();
	}

	public void ensurePlaceholder(String consumerName, EventEnvelope envelope, String envelopeJson) {
		jdbcClient.sql("""
				INSERT INTO processed_events (
				    consumer_name, event_id, call_id, sequence_number, status,
				    attempt_count, deferral_count, envelope
				) VALUES (
				    :consumerName, :eventId, :callId, :sequenceNumber, 'PROCESSING',
				    0, 0, CAST(:envelope AS jsonb)
				)
				ON CONFLICT (consumer_name, event_id) DO NOTHING
				""")
				.param("consumerName", consumerName)
				.param("eventId", envelope.eventId())
				.param("callId", envelope.callId())
				.param("sequenceNumber", envelope.sequenceNumber())
				.param("envelope", envelopeJson)
				.update();
	}

	public void save(String consumerName, EventEnvelope envelope, String envelopeJson, String status, int attemptCount, int deferralCount, String lastError) {
		jdbcClient.sql("""
				INSERT INTO processed_events (
				    consumer_name, event_id, call_id, sequence_number, status,
				    attempt_count, deferral_count, last_error, envelope, processed_at, updated_at
				) VALUES (
				    :consumerName, :eventId, :callId, :sequenceNumber, :status,
				    :attemptCount, :deferralCount, :lastError, CAST(:envelope AS jsonb),
				    CASE WHEN :status = 'COMPLETED' THEN CURRENT_TIMESTAMP ELSE NULL END,
				    CURRENT_TIMESTAMP
				)
				ON CONFLICT (consumer_name, event_id) DO UPDATE SET
				    status = EXCLUDED.status,
				    attempt_count = EXCLUDED.attempt_count,
				    deferral_count = EXCLUDED.deferral_count,
				    last_error = EXCLUDED.last_error,
				    envelope = EXCLUDED.envelope,
				    processed_at = CASE
				        WHEN EXCLUDED.status = 'COMPLETED' THEN CURRENT_TIMESTAMP
				        ELSE processed_events.processed_at
				    END,
				    updated_at = CURRENT_TIMESTAMP
				""")
				.param("consumerName", consumerName)
				.param("eventId", envelope.eventId())
				.param("callId", envelope.callId())
				.param("sequenceNumber", envelope.sequenceNumber())
				.param("status", status)
				.param("attemptCount", attemptCount)
				.param("deferralCount", deferralCount)
				.param("lastError", lastError)
				.param("envelope", envelopeJson)
				.update();
	}

	public long countStatus(String status) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*)
				FROM processed_events
				WHERE status = :status
				""")
				.param("status", status)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	public long countWithStatus(String consumerName, UUID callId, String status) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*)
				FROM processed_events
				WHERE consumer_name = :consumerName
				  AND call_id = :callId
				  AND status = :status
				""")
				.param("consumerName", consumerName)
				.param("callId", callId)
				.param("status", status)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	public boolean isCompleted(String consumerName, UUID eventId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*)
				FROM processed_events
				WHERE consumer_name = :consumerName
				  AND event_id = :eventId
				  AND status = 'COMPLETED'
				""")
				.param("consumerName", consumerName)
				.param("eventId", eventId)
				.query(Long.class)
				.single();
		return count != null && count > 0;
	}

	public void log(String consumerName, UUID eventId, UUID callId, String step) {
		jdbcClient.sql("""
				INSERT INTO event_processing_log (log_id, consumer_name, event_id, call_id, step)
				VALUES (:logId, :consumerName, :eventId, :callId, :step)
				""")
				.param("logId", UUID.randomUUID())
				.param("consumerName", consumerName)
				.param("eventId", eventId)
				.param("callId", callId)
				.param("step", step)
				.update();
	}

	public List<String> deferredForCall(String consumerName, UUID callId) {
		return jdbcClient.sql("""
				SELECT CAST(envelope AS text)
				FROM processed_events
				WHERE consumer_name = :consumerName
				  AND call_id = :callId
				  AND status = 'DEFERRED'
				ORDER BY sequence_number
				""")
				.param("consumerName", consumerName)
				.param("callId", callId)
				.query(String.class)
				.list();
	}

	public List<String> deferredBatch(String consumerName, int limit) {
		return jdbcClient.sql("""
				SELECT CAST(envelope AS text)
				FROM processed_events
				WHERE consumer_name = :consumerName
				  AND status = 'DEFERRED'
				ORDER BY sequence_number, updated_at
				LIMIT :limit
				""")
				.param("consumerName", consumerName)
				.param("limit", limit)
				.query(String.class)
				.list();
	}

	public int recordFailure(String consumerName, EventEnvelope envelope, String envelopeJson, String safeError) {
		Integer attempts = jdbcClient.sql("""
				INSERT INTO processed_events (
				    consumer_name, event_id, call_id, sequence_number, status,
				    attempt_count, deferral_count, last_error, envelope, updated_at
				) VALUES (
				    :consumerName, :eventId, :callId, :sequenceNumber, 'FAILED',
				    1, 0, :lastError, CAST(:envelope AS jsonb), CURRENT_TIMESTAMP
				)
				ON CONFLICT (consumer_name, event_id) DO UPDATE SET
				    status = 'FAILED',
				    attempt_count = processed_events.attempt_count + 1,
				    last_error = EXCLUDED.last_error,
				    updated_at = CURRENT_TIMESTAMP
				RETURNING attempt_count
				""")
				.param("consumerName", consumerName)
				.param("eventId", envelope.eventId())
				.param("callId", envelope.callId())
				.param("sequenceNumber", envelope.sequenceNumber())
				.param("lastError", safeError)
				.param("envelope", envelopeJson)
				.query(Integer.class)
				.single();
		log(consumerName, envelope.eventId(), envelope.callId(), "FAILED");
		return attempts == null ? 1 : attempts;
	}

	public void markExhausted(String consumerName, UUID eventId) {
		jdbcClient.sql("""
				UPDATE processed_events
				SET status = 'EXHAUSTED',
				    updated_at = CURRENT_TIMESTAMP
				WHERE consumer_name = :consumerName
				  AND event_id = :eventId
				""")
				.param("consumerName", consumerName)
				.param("eventId", eventId)
				.update();
	}

	private ProcessedEventRow mapRow(ResultSet resultSet, int row) throws SQLException {
		return new ProcessedEventRow(
				resultSet.getString("consumer_name"),
				resultSet.getObject("event_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getLong("sequence_number"),
				resultSet.getString("status"),
				resultSet.getInt("attempt_count"),
				resultSet.getInt("deferral_count"),
				resultSet.getString("envelope_text"));
	}

	public record ProcessedEventRow(
			String consumerName,
			UUID eventId,
			UUID callId,
			long sequenceNumber,
			String status,
			int attemptCount,
			int deferralCount,
			String envelopeJson
	) {
	}

}
