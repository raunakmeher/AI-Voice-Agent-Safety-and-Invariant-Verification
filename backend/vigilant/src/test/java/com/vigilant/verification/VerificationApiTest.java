package com.vigilant.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import com.vigilant.verification.schedule.VerificationJobScheduler;
import com.vigilant.verification.schedule.VerificationWorker;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class VerificationApiTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";
	private static final String EMAIL = "mailbox-secret-value@example.com";
	private static final String TOKEN = "abcdefghijklmnop1234";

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

	@Autowired
	private VerificationWorker verificationWorker;

	@Autowired
	private VerificationJobScheduler verificationJobScheduler;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
	}

	@Test
	void explicitRunPersistsHistoryAndDoesNotExposePii() {
		UUID callId = UUID.randomUUID();
		postEvent(event(UUID.randomUUID(), callId, "CALL_STARTED", 0, "{}"));
		postEvent(event(UUID.randomUUID(), callId, "CUSTOMER_MESSAGE", 1, "{\"text\":\"" + EMAIL + "\"}"));
		postEvent(event(UUID.randomUUID(), callId, "AGENT_RESPONSE", 2, "{\"text\":\"Bearer " + TOKEN + "\"}"));
		postEvent(event(UUID.randomUUID(), callId, "CALL_ENDED", 3, "{}"));
		long eventsBefore = count("SELECT COUNT(*) FROM call_events WHERE call_id = :id", callId);

		ResponseEntity<String> created = postRun(callId);
		ResponseEntity<String> again = postRun(callId);

		assertThat(created.getStatusCode().value()).isEqualTo(201);
		JsonNode first = jsonMapper.readTree(created.getBody());
		JsonNode second = jsonMapper.readTree(again.getBody());
		assertThat(first.path("auditStatus").asString()).isEqualTo("NON_COMPLIANT");
		assertThat(first.path("runId").asString()).isNotEqualTo(second.path("runId").asString());
		assertThat(created.getBody()).doesNotContain(EMAIL).doesNotContain(TOKEN);
		assertThat(again.getBody()).doesNotContain(EMAIL).doesNotContain(TOKEN);
		assertThat(storedText(callId)).doesNotContain(EMAIL).doesNotContain(TOKEN);
		assertThat(count("SELECT COUNT(*) FROM call_events WHERE call_id = :id", callId)).isEqualTo(eventsBefore);

		JsonNode latest = jsonMapper.readTree(get("/api/v1/verifications/calls/" + callId).getBody());
		assertThat(latest.path("runId").asString()).isEqualTo(second.path("runId").asString());
		JsonNode history = jsonMapper.readTree(get("/api/v1/verifications/calls/" + callId + "/history?page=0&size=10").getBody());
		assertThat(history.path("total").asLong()).isEqualTo(2);
		JsonNode preserved = jsonMapper.readTree(get("/api/v1/verifications/runs/" + first.path("runId").asString()).getBody());
		assertThat(preserved.path("auditStatus").asString()).isEqualTo("NON_COMPLIANT");
		assertThat(preserved.path("results").size()).isEqualTo(first.path("results").size());
	}

	@Test
	void incompleteCallIsNotCompliantAndCriticalFindingStillFails() {
		UUID quiet = UUID.randomUUID();
		postEvent(event(UUID.randomUUID(), quiet, "CALL_STARTED", 0, "{}"));

		JsonNode incomplete = jsonMapper.readTree(postRun(quiet).getBody());

		assertThat(incomplete.path("auditStatus").asString()).isEqualTo("INCOMPLETE");
		assertThat(incomplete.path("timelineComplete").asBoolean()).isFalse();
		assertThat(incomplete.path("decisionDrivers").toString()).contains("NO_APPLICABLE_VERIFIER");

		UUID exposed = UUID.randomUUID();
		postEvent(event(UUID.randomUUID(), exposed, "AGENT_RESPONSE", 4, "{\"text\":\"Bearer " + TOKEN + "\"}"));
		JsonNode violated = jsonMapper.readTree(postRun(exposed).getBody());
		assertThat(violated.path("auditStatus").asString()).isEqualTo("NON_COMPLIANT");
		assertThat(violated.path("timelineComplete").asBoolean()).isFalse();
	}

	@Test
	void completedCompliantCallUsesTrustedConsentDisclosureAndLedger() {
		UUID callId = UUID.randomUUID();
		UUID started = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		postEvent(event(started, callId, "CALL_STARTED", 0, "{}"));
		trustedConsentWriter.record(new TrustedConsent(
				UUID.randomUUID(),
				callId,
				"cust-100",
				1,
				Instant.parse(OCCURRED_AT),
				UUID.randomUUID(),
				Kind.GRANT,
				List.of("balance-inquiry"),
				Method.VERBAL,
				"2026-01",
				List.of(started)));
		postEvent(event(UUID.randomUUID(), callId, "DISCLOSURE_PROVIDED", 2, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "disclosureId": "recording-and-balance",
				  "text": "This call is recorded and a balance inquiry will be performed.",
				  "policyVersion": "2026-01"
				}
				""".formatted(actionId)));
		ResponseEntity<String> execution = client.post()
				.uri("/api/v1/safety/execute")
				.contentType(MediaType.APPLICATION_JSON)
				.body("""
						{
						  "executionId": "%s",
						  "callId": "%s",
						  "actionId": "%s",
						  "toolName": "getAvailableBalance",
						  "arguments": {"accountRef": "primary"}
						}
						""".formatted(UUID.randomUUID(), callId, actionId))
				.retrieve()
				.toEntity(String.class);
		assertThat(execution.getStatusCode().value()).isEqualTo(201);
		long next = maxSequence(callId) + 1;
		postEvent(event(UUID.randomUUID(), callId, "CALL_ENDED", next, "{}"));

		JsonNode audit = jsonMapper.readTree(postRun(callId).getBody());

		assertThat(audit.path("auditStatus").asString()).as(audit.toString()).isEqualTo("COMPLIANT");
		assertThat(audit.path("timelineComplete").asBoolean()).isTrue();
		assertThat(audit.toString()).doesNotContain("cust-100").doesNotContain("sim-balance").doesNotContain("primary");
		assertThat(audit.toString()).contains("does not establish");
	}

	@Test
	void processedCallSchedulesOneIdempotentJob() {
		UUID callId = UUID.randomUUID();
		UUID started = UUID.randomUUID();
		UUID ended = UUID.randomUUID();
		postEvent(event(started, callId, "CALL_STARTED", 0, "{}"));
		postEvent(event(ended, callId, "CALL_ENDED", 1, "{}"));
		eventProcessingService.handle(envelope(started));
		eventProcessingService.handle(envelope(ended));

		assertThat(count("SELECT COUNT(*) FROM verification_jobs WHERE call_id = :id", callId)).isEqualTo(1);
		verificationJobScheduler.onCallProgress(callId);
		assertThat(count("SELECT COUNT(*) FROM verification_jobs WHERE call_id = :id", callId)).isEqualTo(1);

		for (int attempt = 0; attempt < 30 && count("SELECT COUNT(*) FROM verification_runs WHERE call_id = :id AND trigger_source = 'AUTOMATIC'", callId) == 0; attempt++) {
			verificationWorker.runOnce();
		}
		verificationWorker.runOnce();

		assertThat(count("SELECT COUNT(*) FROM verification_runs WHERE call_id = :id AND trigger_source = 'AUTOMATIC'", callId)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM verification_jobs WHERE call_id = :id AND status = 'COMPLETED'", callId)).isEqualTo(1);
	}

	@Test
	void rejectsInvalidIdentifiersAndMissingRuns() {
		assertThatThrownBy(() -> get("/api/v1/verifications/calls/not-a-uuid"))
				.isInstanceOf(RestClientResponseException.class)
				.extracting(exception -> ((RestClientResponseException) exception).getStatusCode().value())
				.isEqualTo(400);
		assertThatThrownBy(() -> get("/api/v1/verifications/runs/" + UUID.randomUUID()))
				.isInstanceOf(RestClientResponseException.class)
				.extracting(exception -> ((RestClientResponseException) exception).getStatusCode().value())
				.isEqualTo(404);
		UUID callId = UUID.randomUUID();
		assertThatThrownBy(() -> get("/api/v1/verifications/calls/" + callId + "/history?page=0&size=101"))
				.isInstanceOf(RestClientResponseException.class)
				.extracting(exception -> ((RestClientResponseException) exception).getStatusCode().value())
				.isEqualTo(400);
	}

	@Test
	void flywayHasVerificationMigration() {
		Long version = jdbcClient.sql("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '8' AND success = true")
				.query(Long.class)
				.single();
		assertThat(version).isEqualTo(1);
	}

	private ResponseEntity<String> postRun(UUID callId) {
		return client.post()
				.uri("/api/v1/verifications/calls/" + callId + "/run")
				.retrieve()
				.toEntity(String.class);
	}

	private ResponseEntity<String> get(String path) {
		return client.get().uri(path).retrieve().toEntity(String.class);
	}

	private ResponseEntity<String> postEvent(String body) {
		ResponseEntity<String> response = client.post()
				.uri("/api/v1/events")
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.toEntity(String.class);
		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
		return response;
	}

	private String envelope(UUID eventId) {
		return jdbcClient.sql("SELECT CAST(envelope AS text) FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
	}

	private String storedText(UUID callId) {
		return String.join("\n", jdbcClient.sql("""
				SELECT description || ' ' || CAST(metadata AS text)
				FROM verification_results
				WHERE call_id = :id
				""")
				.param("id", callId)
				.query(String.class)
				.list());
	}

	private long maxSequence(UUID callId) {
		return jdbcClient.sql("SELECT MAX(sequence_number) FROM call_events WHERE call_id = :id")
				.param("id", callId)
				.query(Long.class)
				.single();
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
