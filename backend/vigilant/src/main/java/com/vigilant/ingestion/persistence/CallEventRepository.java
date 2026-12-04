package com.vigilant.ingestion.persistence;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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

	private final JdbcClient jdbcClient;

	public CallEventRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public IngestionDecision insert(NewCallEvent event) {
		return decide(INSERT_SQL, event);
	}

	public IngestionDecision classify(NewCallEvent event) {
		return decide(CLASSIFY_SQL, event);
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
