package com.vigilant.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;

import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.json.JsonMapper;

@TestPropertySource(properties = {
		"vigilant.messaging.max-deferrals=2",
		"spring.kafka.producer.properties.max.block.ms=1000",
		"spring.kafka.producer.properties.request.timeout.ms=1000",
		"spring.kafka.producer.properties.delivery.timeout.ms=2000",
		"spring.kafka.producer.properties.retries=0"
})
class ProcessingRecoveryTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private EventProcessingService eventProcessingService;

	@Autowired
	private EventProcessingRepository processingRepository;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
		eventProcessingService.clearFault();
	}

	@Test
	void exhaustedEventCanBeReplayedAndASecondConsumerGroupIsIndependent() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		post(event(eventId, callId, "CALL_STARTED", 0, "{}"));
		String raw = envelope(eventId);

		assertThat(eventProcessingService.handle(raw).kind().name()).isEqualTo("COMPLETED");
		jdbcClient.sql("""
				UPDATE processed_events
				SET status = 'EXHAUSTED'
				WHERE event_id = :eventId
				""")
				.param("eventId", eventId)
				.update();

		assertThat(eventProcessingService.handle(raw).kind().name()).isEqualTo("COMPLETED");
		assertThat(status(eventId, "vigilant.event-processor")).isEqualTo("COMPLETED");

		EventEnvelope parsed = EventEnvelope.parse(raw, jsonMapper);
		processingRepository.save("audit-replay", parsed, raw, "COMPLETED", 1, 0, null);

		assertThat(eventProcessingService.handle(raw).kind().name()).isEqualTo("DUPLICATE");
		assertThat(status(eventId, "vigilant.event-processor")).isEqualTo("COMPLETED");
		assertThat(status(eventId, "audit-replay")).isEqualTo("COMPLETED");
		assertThat(count("SELECT COUNT(*) FROM processed_events WHERE event_id = :id", eventId)).isEqualTo(2);
	}

	@Test
	void deadLetterPublishFailureDoesNotBecomeSuccessfulProcessing() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		post(event(eventId, callId, "CALL_STARTED", 0, "{}"));
		String raw = envelope(eventId);
		eventProcessingService.failAlways(eventId, new DataAccessResourceFailureException("db"));

		assertThat(eventProcessingService.handle(raw).kind().name()).isEqualTo("RETRY");
		assertThat(eventProcessingService.handle(raw).kind().name()).isEqualTo("RETRY");
		assertThatThrownBy(() -> eventProcessingService.handle(raw))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageNotContaining("db")
				.hasMessageNotContaining("PSQLException");

		assertThat(status(eventId, "vigilant.event-processor")).isEqualTo("FAILED");
		assertThat(count("SELECT COUNT(*) FROM call_events WHERE event_id = :id", eventId)).isEqualTo(1);
	}

	@Test
	void sequenceGapExhaustionStaysUnresolvedUntilThePredecessorArrives() {
		UUID callId = UUID.randomUUID();
		UUID origin = UUID.randomUUID();
		UUID missing = UUID.randomUUID();
		UUID trailing = UUID.randomUUID();
		post(event(origin, callId, "CALL_STARTED", 0, "{}"));
		post(event(trailing, callId, "CALL_ENDED", 2, "{}"));
		assertThat(eventProcessingService.handle(envelope(origin)).kind().name()).isEqualTo("COMPLETED");
		String late = envelope(trailing);

		assertThat(eventProcessingService.handle(late).kind().name()).isEqualTo("DEFERRED");
		assertThatThrownBy(() -> eventProcessingService.handle(late)).isInstanceOf(IllegalStateException.class);
		assertThat(status(trailing, "vigilant.event-processor")).isEqualTo("FAILED");
		assertThat(count("SELECT COUNT(*) FROM processed_events WHERE event_id = :id AND status = 'COMPLETED'", trailing)).isZero();

		post(event(missing, callId, "IDENTITY_VERIFIED", 1, "{}"));
		assertThat(eventProcessingService.handle(envelope(missing)).kind().name()).isEqualTo("COMPLETED");
		assertThat(eventProcessingService.handle(late).kind().name()).isEqualTo("COMPLETED");
		assertThat(status(trailing, "vigilant.event-processor")).isEqualTo("COMPLETED");
	}

	private void post(String body) {
		var response = client.post()
				.uri("/api/v1/events")
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.toEntity(String.class);
		assertThat(response.getStatusCode().value()).isEqualTo(202);
	}

	private String envelope(UUID eventId) {
		return jdbcClient.sql("SELECT CAST(envelope AS text) FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
	}

	private String status(UUID eventId, String consumer) {
		return jdbcClient.sql("""
				SELECT status FROM processed_events
				WHERE event_id = :eventId AND consumer_name = :consumer
				""")
				.param("eventId", eventId)
				.param("consumer", consumer)
				.query(String.class)
				.single();
	}

	private long count(String sql, UUID id) {
		Long count = jdbcClient.sql(sql).param("id", id).query(Long.class).single();
		return count == null ? 0L : count;
	}

	private static String event(UUID eventId, UUID callId, String eventType, long sequence, String payload) {
		return """
				{
				  "eventId": "%s",
				  "callId": "%s",
				  "customerReference": "cust-100",
				  "eventType": "%s",
				  "sequenceNumber": %d,
				  "occurredAt": "%s",
				  "payload": %s
				}
				""".formatted(eventId, callId, eventType, sequence, OCCURRED_AT, payload);
	}

}
