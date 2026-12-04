package com.vigilant.ingestion.outbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.persistence.NewCallEvent;
import com.vigilant.messaging.EventEnvelope;

import tools.jackson.databind.json.JsonMapper;

@Repository
public class OutboxRepository {

	private final JdbcClient jdbcClient;
	private final JsonMapper jsonMapper;

	public OutboxRepository(JdbcClient jdbcClient, JsonMapper jsonMapper) {
		this.jdbcClient = jdbcClient;
		this.jsonMapper = jsonMapper;
	}

	public void enqueue(NewCallEvent event, EventAdmission admission, Instant receivedAt) {
		EventEnvelope envelope = EventEnvelope.create(event, receivedAt, admission, jsonMapper);
		jdbcClient.sql("""
				INSERT INTO event_outbox (
				    outbox_id, event_id, call_id, sequence_number, event_type, envelope, status, attempt_count
				) VALUES (
				    :outboxId, :eventId, :callId, :sequenceNumber, :eventType, CAST(:envelope AS jsonb), 'PENDING', 0
				)
				""")
				.param("outboxId", UUID.randomUUID())
				.param("eventId", event.eventId())
				.param("callId", event.callId())
				.param("sequenceNumber", event.sequenceNumber())
				.param("eventType", event.eventType().name())
				.param("envelope", envelope.toJson(jsonMapper))
				.update();
	}

	/**
	 * Claims a batch and commits before any network call. A crash after this
	 * update and before markPublished can publish the same record twice.
	 * {@code FOR UPDATE SKIP LOCKED} keeps two publishers from claiming one row.
	 */
	public List<ClaimedOutbox> claim(int batchSize, Instant staleBefore) {
		return claim(null, batchSize, staleBefore);
	}

	public List<ClaimedOutbox> claimForCall(UUID callId, int batchSize, Instant staleBefore) {
		return claim(callId, batchSize, staleBefore);
	}

	private List<ClaimedOutbox> claim(UUID callId, int batchSize, Instant staleBefore) {
		String callFilter = callId == null ? "" : " AND call_id = :callId";
		JdbcClient.StatementSpec statement = jdbcClient.sql("""
				WITH claimed AS (
				    SELECT outbox_id
				    FROM event_outbox
				    WHERE (status IN ('PENDING', 'FAILED')
				       OR (status = 'PUBLISHING' AND last_attempt_at < :staleBefore))
				      %s
				    ORDER BY sequence_number, created_at
				    LIMIT :batchSize
				    FOR UPDATE SKIP LOCKED
				)""".formatted(callFilter) + """
				UPDATE event_outbox AS outbox
				SET status = 'PUBLISHING',
				    attempt_count = outbox.attempt_count + 1,
				    last_attempt_at = CURRENT_TIMESTAMP,
				    last_error = NULL
				FROM claimed
				WHERE outbox.outbox_id = claimed.outbox_id
				RETURNING outbox.outbox_id, outbox.event_id, outbox.call_id,
				          CAST(outbox.envelope AS text) AS envelope_text, outbox.attempt_count
				""");
		statement = statement
				.param("staleBefore", OffsetDateTime.ofInstant(staleBefore, ZoneOffset.UTC))
				.param("batchSize", batchSize);
		if (callId != null) {
			statement = statement.param("callId", callId);
		}
		return statement.query(this::mapClaim).list();
	}

	public void markPublished(UUID outboxId) {
		jdbcClient.sql("""
				UPDATE event_outbox
				SET status = 'PUBLISHED',
				    published_at = CURRENT_TIMESTAMP,
				    last_error = NULL
				WHERE outbox_id = :outboxId
				  AND status = 'PUBLISHING'
				""")
				.param("outboxId", outboxId)
				.update();
	}

	public void markFailed(UUID outboxId, String safeError) {
		jdbcClient.sql("""
				UPDATE event_outbox
				SET status = 'FAILED',
				    last_error = :lastError
				WHERE outbox_id = :outboxId
				  AND status = 'PUBLISHING'
				""")
				.param("outboxId", outboxId)
				.param("lastError", safeError)
				.update();
	}

	public long countUnpublished() {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*)
				FROM event_outbox
				WHERE status <> 'PUBLISHED'
				""")
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private ClaimedOutbox mapClaim(ResultSet resultSet, int row) throws SQLException {
		return new ClaimedOutbox(
				resultSet.getObject("outbox_id", UUID.class),
				resultSet.getObject("event_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getString("envelope_text"),
				resultSet.getInt("attempt_count"));
	}

	public record ClaimedOutbox(
			UUID outboxId,
			UUID eventId,
			UUID callId,
			String envelopeJson,
			int attemptCount
	) {
	}

}
