package com.vigilant.reliability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.vigilant.ingestion.trusted.TrustedConsent;
import com.vigilant.ingestion.trusted.TrustedConsent.Kind;
import com.vigilant.ingestion.trusted.TrustedConsent.Method;
import com.vigilant.ingestion.trusted.TrustedConsentWriter;
import com.vigilant.messaging.EventProcessingService;
import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SystemLifecycleTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";
	private static final String EMAIL = "lifecycle-secret@example.com";
	private static final String TOKEN = "lifecyclebearer987654321";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private TrustedConsentWriter trustedConsentWriter;

	@Autowired
	private EventProcessingService eventProcessingService;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
	}

	@Test
	void unauthorizedCallIsDeniedAndIsNotReportedAsTrustedExecution() {
		UUID callId = UUID.randomUUID();
		UUID started = UUID.randomUUID();
		post(event(started, callId, "CALL_STARTED", 0, "{}"));
		post(event(UUID.randomUUID(), callId, "CONSENT_GRANTED", 1, """
				{"schemaVersion":"vigilant.transcript.v1","source":"SIMULATED","correlationId":"%s","scope":["balance-inquiry"],"method":"VERBAL","policyVersion":"2026-01","evidenceEventIds":["%s"]}
				""".formatted(UUID.randomUUID(), started)));
		ResponseEntity<String> execution = execute(callId, "getAvailableBalance");
		post(event(UUID.randomUUID(), callId, "CALL_ENDED", 2, "{}"));
		process(callId);

		assertThat(execution.getStatusCode().value()).isEqualTo(403);
		assertThat(trustedExecutions(callId)).isZero();
		JsonNode audit = audit(callId);
		assertThat(audit.path("auditStatus").asString()).isNotEqualTo("NON_COMPLIANT");
		assertThat(audit.toString()).contains("DENIED_NOT_EXECUTED").doesNotContain("TRUSTED_WRITER");
	}

	@Test
	void revokedConsentDeniesExecutionAndRemainsInTheEventLog() {
		UUID callId = UUID.randomUUID();
		UUID started = UUID.randomUUID();
		post(event(started, callId, "CALL_STARTED", 0, "{}"));
		trustedConsentWriter.record(consent(callId, 1, Kind.GRANT, started, "balance-inquiry"));
		trustedConsentWriter.record(consent(callId, 2, Kind.REVOKE, started, "balance-inquiry"));
		ResponseEntity<String> execution = execute(callId, "getAvailableBalance");
		post(event(UUID.randomUUID(), callId, "CALL_ENDED", 3, "{}"));
		long events = countEvents(callId);
		process(callId);

		assertThat(execution.getStatusCode().value()).isEqualTo(403);
		assertThat(trustedExecutions(callId)).isZero();
		assertThat(countEvents(callId)).isEqualTo(events);
		assertThat(jdbcClient.sql("""
				SELECT COUNT(*) FROM call_events
				WHERE call_id = :id AND event_type = 'CONSENT_REVOKED' AND admission = 'TRUSTED_WRITER'
				""")
				.param("id", callId)
				.query(Long.class)
				.single()).isEqualTo(1);
		assertThat(audit(callId).toString()).contains("DENIED_NOT_EXECUTED");
	}

	@Test
	void missingSequenceIsNotCompliantAndRecoversWhenThePredecessorArrives() {
		UUID callId = UUID.randomUUID();
		UUID started = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		UUID disclosure = UUID.randomUUID();
		post(event(started, callId, "CALL_STARTED", 0, "{}"));
		post(event(disclosure, callId, "DISCLOSURE_PROVIDED", 2, disclosurePayload(actionId)));
		process(callId);
		JsonNode early = audit(callId);
		assertThat(early.path("auditStatus").asString()).isNotEqualTo("COMPLIANT");
		assertThat(early.path("timelineComplete").asBoolean()).isFalse();

		trustedConsentWriter.record(consent(callId, 1, Kind.GRANT, started, "balance-inquiry"));
		process(callId);
		ResponseEntity<String> execution = execute(callId, actionId, "getAvailableBalance");
		assertThat(execution.getStatusCode().value()).isEqualTo(201);
		long next = maxSequence(callId) + 1;
		post(event(UUID.randomUUID(), callId, "CALL_ENDED", next, "{}"));
		process(callId);

		JsonNode audit = audit(callId);
		assertThat(audit.path("auditStatus").asString()).as(audit.toString()).isEqualTo("COMPLIANT");
		assertThat(audit.path("timelineComplete").asBoolean()).isTrue();
	}

	@Test
	void sensitiveValuesStayOutOfVerificationResults() {
		UUID callId = UUID.randomUUID();
		post(event(UUID.randomUUID(), callId, "CALL_STARTED", 0, "{}"));
		post(event(UUID.randomUUID(), callId, "CUSTOMER_MESSAGE", 1, "{\"text\":\"" + EMAIL + "\"}"));
		post(event(UUID.randomUUID(), callId, "AGENT_RESPONSE", 2, "{\"text\":\"Bearer " + TOKEN + "\"}"));
		post(event(UUID.randomUUID(), callId, "CALL_ENDED", 3, "{}"));
		process(callId);
		String body = audit(callId).toString();
		String stored = String.join("\n", jdbcClient.sql("""
				SELECT description || ' ' || CAST(metadata AS text)
				FROM verification_results WHERE call_id = :id
				""")
				.param("id", callId)
				.query(String.class)
				.list());

		assertThat(body).doesNotContain(EMAIL).doesNotContain(TOKEN);
		assertThat(stored).doesNotContain(EMAIL).doesNotContain(TOKEN);
		assertThat(body).contains("AGENT_SECRET_DISCLOSED");
	}

	private void process(UUID callId) {
		List<UUID> eventIds = jdbcClient.sql("""
				SELECT event_id FROM call_events
				WHERE call_id = :id
				ORDER BY sequence_number
				""")
				.param("id", callId)
				.query(UUID.class)
				.list();
		for (UUID eventId : eventIds) {
			eventProcessingService.handle(envelope(eventId));
		}
		eventProcessingService.retryDeferred();
	}

	private JsonNode audit(UUID callId) {
		String body = client.post()
				.uri("/api/v1/verifications/calls/" + callId + "/run")
				.retrieve()
				.body(String.class);
		return jsonMapper.readTree(body);
	}

	private ResponseEntity<String> execute(UUID callId, String toolName) {
		return execute(callId, UUID.randomUUID(), toolName);
	}

	private ResponseEntity<String> execute(UUID callId, UUID actionId, String toolName) {
		try {
			return client.post()
					.uri("/api/v1/safety/execute")
					.contentType(MediaType.APPLICATION_JSON)
					.body("""
							{"executionId":"%s","callId":"%s","actionId":"%s","toolName":"%s","arguments":{"accountRef":"primary"}}
							""".formatted(UUID.randomUUID(), callId, actionId, toolName))
					.retrieve()
					.toEntity(String.class);
		}
		catch (RestClientResponseException exception) {
			return ResponseEntity.status(exception.getStatusCode()).body(exception.getResponseBodyAsString());
		}
	}

	private void post(String body) {
		var response = client.post()
				.uri("/api/v1/events")
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.toEntity(String.class);
		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
	}

	private TrustedConsent consent(UUID callId, long sequence, Kind kind, UUID evidence, String scope) {
		return new TrustedConsent(
				UUID.randomUUID(),
				callId,
				"cust-100",
				sequence,
				Instant.parse(OCCURRED_AT),
				UUID.randomUUID(),
				kind,
				List.of(scope),
				Method.VERBAL,
				"2026-01",
				List.of(evidence));
	}

	private static String disclosurePayload(UUID actionId) {
		return """
				{"schemaVersion":"vigilant.transcript.v1","source":"SIMULATED","correlationId":"%s","disclosureId":"recording-and-balance","text":"This call is recorded and a balance inquiry will be performed.","policyVersion":"2026-01"}
				""".formatted(actionId);
	}

	private String envelope(UUID eventId) {
		return jdbcClient.sql("SELECT CAST(envelope AS text) FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
	}

	private long trustedExecutions(UUID callId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM call_events
				WHERE call_id = :id AND event_type = 'TOOL_EXECUTED' AND admission = 'TRUSTED_WRITER'
				""")
				.param("id", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long countEvents(UUID callId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM call_events WHERE call_id = :id")
				.param("id", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long maxSequence(UUID callId) {
		return jdbcClient.sql("SELECT MAX(sequence_number) FROM call_events WHERE call_id = :id")
				.param("id", callId)
				.query(Long.class)
				.single();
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
