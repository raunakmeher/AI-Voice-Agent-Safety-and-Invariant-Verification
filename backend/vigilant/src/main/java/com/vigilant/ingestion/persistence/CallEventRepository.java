package com.vigilant.ingestion.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.outbox.OutboxRepository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class CallEventRepository {

	/**
	 * {@code ON CONFLICT DO NOTHING} handles both the event id primary key and the
	 * call/sequence unique key. A bare conflict target keeps the transaction usable
	 * when two sessions race; the statement then reports which row won.
	 */
	private static final String INSERT_SQL = """
			WITH attempted AS (
			    INSERT INTO call_events (
			        event_id,
			        call_id,
			        customer_reference,
			        event_type,
			        sequence_number,
			        occurred_at,
			        payload
			    ) VALUES (
			        :eventId,
			        :callId,
			        :customerReference,
			        :eventType,
			        :sequenceNumber,
			        :occurredAt,
			        CAST(:payload AS jsonb)
			    )
			    ON CONFLICT DO NOTHING
			    RETURNING event_id
			)
			SELECT CASE
			    WHEN EXISTS (SELECT 1 FROM attempted) THEN 'ACCEPTED'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			          AND call_id = :callId
			          AND customer_reference = :customerReference
			          AND event_type = :eventType
			          AND sequence_number = :sequenceNumber
			          AND occurred_at = :occurredAt
			          AND payload = CAST(:payload AS jsonb)
			    ) THEN 'DUPLICATE'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			    ) THEN 'CONFLICT_EVENT'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE call_id = :callId
			          AND sequence_number = :sequenceNumber
			    ) THEN 'CONFLICT_SEQUENCE'
			    ELSE 'RETRY'
			END AS outcome
			""";

	private static final String CLASSIFY_SQL = """
			SELECT CASE
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			          AND call_id = :callId
			          AND customer_reference = :customerReference
			          AND event_type = :eventType
			          AND sequence_number = :sequenceNumber
			          AND occurred_at = :occurredAt
			          AND payload = CAST(:payload AS jsonb)
			    ) THEN 'DUPLICATE'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			    ) THEN 'CONFLICT_EVENT'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE call_id = :callId
			          AND sequence_number = :sequenceNumber
			    ) THEN 'CONFLICT_SEQUENCE'
			    ELSE 'RETRY'
			END AS outcome
			""";

	private static final TypeReference<Map<String, Object>> PAYLOAD_TYPE = new TypeReference<>() {
	};

	/**
	 * Trusted rows name the admission in SQL. Callers cannot pass an admission value.
	 */
	private static final String INSERT_TRUSTED_SQL = """
			WITH attempted AS (
			    INSERT INTO call_events (
			        event_id,
			        call_id,
			        customer_reference,
			        event_type,
			        sequence_number,
			        occurred_at,
			        payload,
			        admission
			    ) VALUES (
			        :eventId,
			        :callId,
			        :customerReference,
			        :eventType,
			        :sequenceNumber,
			        :occurredAt,
			        CAST(:payload AS jsonb),
			        'TRUSTED_WRITER'
			    )
			    ON CONFLICT DO NOTHING
			    RETURNING event_id
			)
			SELECT CASE
			    WHEN EXISTS (SELECT 1 FROM attempted) THEN 'ACCEPTED'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			          AND call_id = :callId
			          AND customer_reference = :customerReference
			          AND event_type = :eventType
			          AND sequence_number = :sequenceNumber
			          AND occurred_at = :occurredAt
			          AND payload = CAST(:payload AS jsonb)
			          AND admission = 'TRUSTED_WRITER'
			    ) THEN 'DUPLICATE'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			    ) THEN 'CONFLICT_EVENT'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE call_id = :callId
			          AND sequence_number = :sequenceNumber
			    ) THEN 'CONFLICT_SEQUENCE'
			    ELSE 'RETRY'
			END AS outcome
			""";

	private static final String CLASSIFY_TRUSTED_SQL = """
			SELECT CASE
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			          AND call_id = :callId
			          AND customer_reference = :customerReference
			          AND event_type = :eventType
			          AND sequence_number = :sequenceNumber
			          AND occurred_at = :occurredAt
			          AND payload = CAST(:payload AS jsonb)
			          AND admission = 'TRUSTED_WRITER'
			    ) THEN 'DUPLICATE'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE event_id = :eventId
			    ) THEN 'CONFLICT_EVENT'
			    WHEN EXISTS (
			        SELECT 1
			        FROM call_events
			        WHERE call_id = :callId
			          AND sequence_number = :sequenceNumber
			    ) THEN 'CONFLICT_SEQUENCE'
			    ELSE 'RETRY'
			END AS outcome
			""";

	private static final String FIND_BY_CALL_SQL = """
			SELECT event_id, call_id, customer_reference, event_type, sequence_number,
			       occurred_at, CAST(payload AS text) AS payload_text, received_at
			FROM call_events
			WHERE call_id = :callId
			ORDER BY sequence_number ASC
			""";

	private static final String FIND_ADMITTED_BY_CALL_SQL = """
			SELECT event_id, call_id, customer_reference, event_type, sequence_number,
			       occurred_at, CAST(payload AS text) AS payload_text, received_at, admission
			FROM call_events
			WHERE call_id = :callId
			ORDER BY sequence_number ASC
			""";

	private final JdbcClient jdbcClient;
	private final JsonMapper jsonMapper;
	private final OutboxRepository outboxRepository;

	public CallEventRepository(JdbcClient jdbcClient, JsonMapper jsonMapper, OutboxRepository outboxRepository) {
		this.jdbcClient = jdbcClient;
		this.jsonMapper = jsonMapper;
		this.outboxRepository = outboxRepository;
	}

	public IngestionDecision insert(NewCallEvent event) {
		IngestionDecision decision = decide(INSERT_SQL, event);
		if (decision == IngestionDecision.ACCEPTED) {
			outboxRepository.enqueue(event, EventAdmission.PUBLIC, receivedAt(event.eventId()));
		}
		return decision;
	}

	public IngestionDecision classify(NewCallEvent event) {
		return decide(CLASSIFY_SQL, event);
	}

	public IngestionDecision insertTrusted(NewCallEvent event) {
		IngestionDecision decision = decide(INSERT_TRUSTED_SQL, event);
		if (decision == IngestionDecision.ACCEPTED) {
			outboxRepository.enqueue(event, EventAdmission.TRUSTED_WRITER, receivedAt(event.eventId()));
		}
		return decision;
	}

	public IngestionDecision insertTrustedConsent(NewCallEvent event) {
		if (event.eventType() != EventType.CONSENT_GRANTED && event.eventType() != EventType.CONSENT_REVOKED) {
			throw new IllegalArgumentException("Only consent events can be recorded by the trusted consent writer");
		}
		return insertTrusted(event);
	}

	public long nextSequenceNumber(UUID callId) {
		Long max = jdbcClient.sql("""
				SELECT MAX(sequence_number)
				FROM call_events
				WHERE call_id = :callId
				""")
				.param("callId", callId)
				.query(Long.class)
				.single();
		return max == null ? 0L : max + 1L;
	}

	public IngestionDecision classifyTrusted(NewCallEvent event) {
		return decide(CLASSIFY_TRUSTED_SQL, event);
	}

	public List<CallEvent> findByCallIdOrderBySequenceNumber(UUID callId) {
		return jdbcClient.sql(FIND_BY_CALL_SQL)
				.param("callId", callId)
				.query((resultSet, row) -> mapEvent(resultSet))
				.list();
	}

	public java.util.Optional<StoredCallEventRow> findStoredByEventId(UUID eventId) {
		return jdbcClient.sql("""
				SELECT event_id, call_id, event_type, sequence_number, occurred_at,
				       CAST(payload AS text) AS payload_text, received_at, admission
				FROM call_events
				WHERE event_id = :eventId
				""")
				.param("eventId", eventId)
				.query((resultSet, row) -> new StoredCallEventRow(
						resultSet.getObject("event_id", UUID.class),
						resultSet.getObject("call_id", UUID.class),
						EventType.valueOf(resultSet.getString("event_type")),
						resultSet.getLong("sequence_number"),
						resultSet.getObject("occurred_at", OffsetDateTime.class).toInstant(),
						resultSet.getString("payload_text"),
						resultSet.getObject("received_at", OffsetDateTime.class).toInstant(),
						EventAdmission.valueOf(resultSet.getString("admission"))))
				.optional();
	}

	public List<Long> sequenceNumbersBefore(UUID callId, long sequenceNumber) {
		return jdbcClient.sql("""
				SELECT sequence_number
				FROM call_events
				WHERE call_id = :callId
				  AND sequence_number < :sequenceNumber
				ORDER BY sequence_number
				""")
				.param("callId", callId)
				.param("sequenceNumber", sequenceNumber)
				.query(Long.class)
				.list();
	}

	public java.util.Optional<UUID> eventIdForSequence(UUID callId, long sequenceNumber) {
		return jdbcClient.sql("""
				SELECT event_id
				FROM call_events
				WHERE call_id = :callId
				  AND sequence_number = :sequenceNumber
				""")
				.param("callId", callId)
				.param("sequenceNumber", sequenceNumber)
				.query(UUID.class)
				.optional();
	}

	private Instant receivedAt(UUID eventId) {
		return jdbcClient.sql("SELECT received_at FROM call_events WHERE event_id = :eventId")
				.param("eventId", eventId)
				.query(OffsetDateTime.class)
				.single()
				.toInstant();
	}

	public List<AdmittedCallEvent> findAdmittedByCallIdOrderBySequenceNumber(UUID callId) {
		return jdbcClient.sql(FIND_ADMITTED_BY_CALL_SQL)
				.param("callId", callId)
				.query((resultSet, row) -> new AdmittedCallEvent(
						mapEvent(resultSet),
						EventAdmission.valueOf(resultSet.getString("admission"))))
				.list();
	}

	private CallEvent mapEvent(ResultSet resultSet) throws SQLException {
		return new CallEvent(
				resultSet.getObject("event_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getString("customer_reference"),
				EventType.valueOf(resultSet.getString("event_type")),
				resultSet.getLong("sequence_number"),
				resultSet.getObject("occurred_at", OffsetDateTime.class).toInstant(),
				jsonMapper.readValue(resultSet.getString("payload_text"), PAYLOAD_TYPE),
				resultSet.getObject("received_at", OffsetDateTime.class).toInstant());
	}

	private IngestionDecision decide(String sql, NewCallEvent event) {
		String outcome = bind(sql, event)
				.query(String.class)
				.single();
		return IngestionDecision.valueOf(outcome.trim());
	}

	private JdbcClient.StatementSpec bind(String sql, NewCallEvent event) {
		return jdbcClient.sql(sql)
				.param("eventId", event.eventId())
				.param("callId", event.callId())
				.param("customerReference", event.customerReference())
				.param("eventType", event.eventType().name())
				.param("sequenceNumber", event.sequenceNumber())
				.param("occurredAt", OffsetDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC))
				.param("payload", event.payloadJson());
	}

}
