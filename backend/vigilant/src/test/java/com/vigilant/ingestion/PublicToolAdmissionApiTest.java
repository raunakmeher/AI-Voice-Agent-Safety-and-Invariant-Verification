package com.vigilant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.domain.IngestionStatus;
import com.vigilant.ingestion.trusted.TrustedToolExecution;
import com.vigilant.ingestion.trusted.TrustedToolExecution.Status;
import com.vigilant.ingestion.trusted.TrustedToolExecutionWriter;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;
import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PublicToolAdmissionApiTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private TranscriptProfileValidator transcriptProfileValidator;

	@Autowired
	private TrustedToolExecutionWriter trustedToolExecutionWriter;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void publicVersionedTrustedExecutionIsRejectedAndStoredNowhere() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String payload = trustedExecutionPayload();
		String body = event(eventId, callId, "TOOL_EXECUTED", 1, payload);

		assertThatCode(() -> transcriptProfileValidator.validate(request(eventId, callId, EventType.TOOL_EXECUTED, 1, payload)))
				.doesNotThrowAnyException();

		ResponseEntity<String> response = post(body);

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(400);
		assertThat(response.getBody()).contains("Validation failed", "payload.source", "payload.evidenceTrust");
		assertThat(response.getBody()).doesNotContain("PSQLException", "call_events");
		assertThat(countByEvent(eventId)).isZero();
		assertThat(countByCall(callId)).isZero();
	}

	@Test
	void publicVersionedRuntimeToolRequestIsRejected() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String payload = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "EXECUTION_RUNTIME",
				  "correlationId": "%s",
				  "actionId": "%s",
				  "toolName": "getAvailableBalance",
				  "arguments": {"accountRef": "primary"}
				}
				""".formatted(UUID.randomUUID(), UUID.randomUUID());

		ResponseEntity<String> response = post(event(eventId, callId, "TOOL_REQUESTED", 1, payload));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(400);
		assertThat(response.getBody()).contains("Validation failed", "payload.source");
		assertThat(countByEvent(eventId)).isZero();
	}

	@Test
	void publicVersionedSimulatedToolEventsRemainAccepted() {
		UUID callId = UUID.randomUUID();
		UUID requestId = UUID.randomUUID();
		UUID executedId = UUID.randomUUID();
		UUID correlationId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();

		ResponseEntity<String> requested = post(event(requestId, callId, "TOOL_REQUESTED", 1, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "actionId": "%s",
				  "toolName": "getAvailableBalance",
				  "arguments": {"accountRef": "primary"}
				}
				""".formatted(correlationId, actionId)));
		ResponseEntity<String> executed = post(event(executedId, callId, "TOOL_EXECUTED", 2, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "actionId": "%s",
				  "toolName": "getAvailableBalance",
				  "status": "SUCCEEDED",
				  "evidenceTrust": "SIMULATED"
				}
				""".formatted(correlationId, actionId)));

		assertThat(requested.getStatusCode().value()).as(requested.getBody()).isEqualTo(202);
		assertThat(executed.getStatusCode().value()).as(executed.getBody()).isEqualTo(202);
		assertThat(admission(requestId)).isEqualTo("PUBLIC");
		assertThat(admission(executedId)).isEqualTo("PUBLIC");
		assertThat(payload(executedId).path("source").asString()).isEqualTo("SIMULATED");
		assertThat(payload(executedId).path("evidenceTrust").asString()).isEqualTo("SIMULATED");
	}

	@Test
	void unversionedToolExecutionRemainsAccepted() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();

		ResponseEntity<String> response = post(event(eventId, callId, "TOOL_EXECUTED", 4, "{\"attempt\":1}"));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
		assertThat(admission(eventId)).isEqualTo("PUBLIC");
	}

	@Test
	void simulatedToolEventKeepsIdempotencyAndConflictBehavior() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String body = event(eventId, callId, "TOOL_EXECUTED", 3, simulatedExecution("getAvailableBalance"));

		ResponseEntity<String> created = post(body);
		Instant receivedAt = receivedAt(eventId);
		ResponseEntity<String> duplicate = post(body);
		ResponseEntity<String> conflict = post(event(eventId, callId, "TOOL_EXECUTED", 3, simulatedExecution("getRecordedBalance")));

		assertThat(created.getStatusCode().value()).isEqualTo(202);
		assertThat(duplicate.getStatusCode().value()).as(duplicate.getBody()).isEqualTo(200);
		assertThat(jsonMapper.readTree(duplicate.getBody()).path("status").asString()).isEqualTo("DUPLICATE");
		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(conflict.getBody()).contains("different content");
		assertThat(receivedAt(eventId)).isEqualTo(receivedAt);
		assertThat(admission(eventId)).isEqualTo("PUBLIC");
		assertThat(payload(eventId).path("toolName").asString()).isEqualTo("getAvailableBalance");
		assertThat(countByEvent(eventId)).isEqualTo(1);
	}

	@Test
	void trustedWriterStoresRuntimeEvidenceWithTrustedAdmission() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		TrustedToolExecution execution = execution(eventId, callId, 6);

		var result = trustedToolExecutionWriter.record(execution);
		Instant receivedAt = receivedAt(eventId);
		var duplicate = trustedToolExecutionWriter.record(execution);

		assertThat(result.status()).isEqualTo(HttpStatus.ACCEPTED);
		assertThat(result.response().status()).isEqualTo(IngestionStatus.ACCEPTED);
		assertThat(duplicate.status()).isEqualTo(HttpStatus.OK);
		assertThat(duplicate.response().status()).isEqualTo(IngestionStatus.DUPLICATE);
		assertThat(admission(eventId)).isEqualTo("TRUSTED_WRITER");
		JsonNode stored = payload(eventId);
		assertThat(stored.path("schemaVersion").asString()).isEqualTo("vigilant.transcript.v1");
		assertThat(stored.path("source").asString()).isEqualTo("EXECUTION_RUNTIME");
		assertThat(stored.path("evidenceTrust").asString()).isEqualTo("TRUSTED");
		assertThat(stored.path("toolName").asString()).isEqualTo("getAvailableBalance");
		assertThat(stored.path("resultRef").asString()).isEqualTo("exec-8c2f1a40");
		assertThat(stored.has("admission")).isFalse();
		assertThat(receivedAt(eventId)).isEqualTo(receivedAt);
		assertThat(countByEvent(eventId)).isEqualTo(1);
	}

	@Test
	void publicIngestionCannotOverwriteOrPromoteATrustedRow() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		trustedToolExecutionWriter.record(execution(eventId, callId, 8));
		Instant receivedAt = receivedAt(eventId);

		ResponseEntity<String> trustedClaim = post(event(eventId, callId, "TOOL_EXECUTED", 8, trustedExecutionPayload()));
		ResponseEntity<String> differentContent = post(event(
				eventId, callId, "TOOL_EXECUTED", 8, simulatedExecution("getAvailableBalance")));
		ResponseEntity<String> sequenceConflict = post(event(
				UUID.randomUUID(), callId, "TOOL_EXECUTED", 8, simulatedExecution("getAvailableBalance")));

		assertThat(trustedClaim.getStatusCode().value()).as(trustedClaim.getBody()).isEqualTo(400);
		assertThat(differentContent.getStatusCode().value()).as(differentContent.getBody()).isEqualTo(409);
		assertThat(sequenceConflict.getStatusCode().value()).as(sequenceConflict.getBody()).isEqualTo(409);
		assertThat(admission(eventId)).isEqualTo("TRUSTED_WRITER");
		assertThat(payload(eventId).path("source").asString()).isEqualTo("EXECUTION_RUNTIME");
		assertThat(payload(eventId).path("evidenceTrust").asString()).isEqualTo("TRUSTED");
		assertThat(receivedAt(eventId)).isEqualTo(receivedAt);
		assertThat(countByCall(callId)).isEqualTo(1);
	}

	private TrustedToolExecution execution(UUID eventId, UUID callId, long sequenceNumber) {
		return new TrustedToolExecution(
				eventId,
				callId,
				"cust-100",
				sequenceNumber,
				Instant.parse(OCCURRED_AT),
				UUID.randomUUID(),
				UUID.randomUUID(),
				"getAvailableBalance",
				Status.SUCCEEDED,
				"exec-8c2f1a40",
				"COMPLETED",
				null);
	}

	private EventIngestionRequest request(
			UUID eventId,
			UUID callId,
			EventType eventType,
			long sequenceNumber,
			String payload) {
		return new EventIngestionRequest(
				eventId,
				callId,
				"cust-100",
				eventType,
				sequenceNumber,
				Instant.parse(OCCURRED_AT),
				jsonMapper.readValue(payload, new tools.jackson.core.type.TypeReference<>() {
				}));
	}

	private String trustedExecutionPayload() {
		return """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "EXECUTION_RUNTIME",
				  "correlationId": "%s",
				  "actionId": "%s",
				  "toolName": "getAvailableBalance",
				  "status": "SUCCEEDED",
				  "evidenceTrust": "TRUSTED",
				  "resultRef": "exec-8c2f1a40",
				  "outcomeCode": "COMPLETED"
				}
				""".formatted(UUID.randomUUID(), UUID.randomUUID());
	}

	private static String simulatedExecution(String toolName) {
		return """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "actionId": "%s",
				  "toolName": "%s",
				  "status": "SUCCEEDED",
				  "evidenceTrust": "SIMULATED"
				}
				""".formatted(UUID.randomUUID(), UUID.randomUUID(), toolName);
	}

	private ResponseEntity<String> post(String json) {
		try {
			return client.post()
					.uri("/api/v1/events")
					.contentType(MediaType.APPLICATION_JSON)
					.body(json)
					.retrieve()
					.toEntity(String.class);
		}
		catch (RestClientResponseException exception) {
			return ResponseEntity.status(exception.getStatusCode())
					.headers(exception.getResponseHeaders())
					.body(exception.getResponseBodyAsString());
		}
	}

	private String admission(UUID eventId) {
		return jdbcClient.sql("SELECT admission FROM call_events WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
	}

	private JsonNode payload(UUID eventId) {
		String json = jdbcClient.sql("SELECT CAST(payload AS text) FROM call_events WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
		return jsonMapper.readTree(json);
	}

	private Instant receivedAt(UUID eventId) {
		return jdbcClient.sql("SELECT received_at FROM call_events WHERE event_id = :id")
				.param("id", eventId)
				.query((resultSet, row) -> resultSet.getObject("received_at", OffsetDateTime.class).toInstant())
				.single();
	}

	private long countByEvent(UUID eventId) {
		return count("SELECT COUNT(*) FROM call_events WHERE event_id = :id", eventId);
	}

	private long countByCall(UUID callId) {
		return count("SELECT COUNT(*) FROM call_events WHERE call_id = :id", callId);
	}

	private long count(String sql, UUID id) {
		Long count = jdbcClient.sql(sql).param("id", id).query(Long.class).single();
		return count == null ? 0L : count;
	}

	private static String event(UUID eventId, UUID callId, String eventType, long sequenceNumber, String payload) {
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
				""".formatted(eventId, callId, eventType, sequenceNumber, OCCURRED_AT, payload);
	}

}
