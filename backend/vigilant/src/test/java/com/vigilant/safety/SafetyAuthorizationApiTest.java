package com.vigilant.safety;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SafetyAuthorizationApiTest extends PostgresIntegrationSupport {

	private static final String RECORDED_MESSAGE =
			"Authorization decision recorded. This does not execute the tool.";

	private static final String DUPLICATE_MESSAGE = "Identical authorization decision already recorded.";

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void newAllowDecisionReturnsCreatedAndPersists() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		ingestConsent(callId, 4, "balance-inquiry");
		UUID decisionId = UUID.randomUUID();

		ResponseEntity<String> response = post(authorization(decisionId, callId, actionId, "getAvailableBalance"));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertRecorded(json, decisionId, callId, actionId, "getAvailableBalance");
		assertThat(json.path("outcome").asString()).isEqualTo("ALLOW");
		assertThat(json.path("reason").asString()).isEqualTo("CONSENT_SATISFIED");
		assertThat(scopeArray(json, "requiredScopes")).containsExactly("balance-inquiry");
		assertThat(scopeArray(json, "missingScopes")).isEmpty();
		assertThat(json.path("sequenceWatermark").asLong()).isEqualTo(4);
		assertThat(json.path("message").asString()).isEqualTo(RECORDED_MESSAGE);

		StoredDecision stored = find(decisionId);
		assertThat(stored.outcome()).isEqualTo("ALLOW");
		assertThat(stored.reason()).isEqualTo("CONSENT_SATISFIED");
		assertThat(stored.requiredScopes()).isEqualTo(List.of("balance-inquiry"));
		assertThat(stored.missingScopes()).isEmpty();
		assertThat(stored.sequenceWatermark()).isEqualTo(4);
		assertThat(stored.decidedAt()).isEqualTo(Instant.parse(json.path("decidedAt").asString()));
		assertThat(countByDecision(decisionId)).isEqualTo(1);
	}

	@Test
	void newDenyDecisionReturnsCreatedAndPersists() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		ingest(callId, "CALL_STARTED", 3, "{}");
		UUID decisionId = UUID.randomUUID();

		ResponseEntity<String> response = post(authorization(decisionId, callId, actionId, "getAvailableBalance"));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("status").asString()).isEqualTo("RECORDED");
		assertThat(json.path("outcome").asString()).isEqualTo("DENY");
		assertThat(json.path("reason").asString()).isEqualTo("MISSING_CONSENT");
		assertThat(scopeArray(json, "requiredScopes")).containsExactly("balance-inquiry");
		assertThat(scopeArray(json, "missingScopes")).containsExactly("balance-inquiry");
		assertThat(json.path("sequenceWatermark").asLong()).isEqualTo(3);

		StoredDecision stored = find(decisionId);
		assertThat(stored.outcome()).isEqualTo("DENY");
		assertThat(stored.reason()).isEqualTo("MISSING_CONSENT");
		assertThat(stored.missingScopes()).containsExactly("balance-inquiry");
		assertThat(stored.sequenceWatermark()).isEqualTo(3);
		assertThat(countByDecision(decisionId)).isEqualTo(1);
	}

	@Test
	void unknownToolIsRecordedAsDeny() {
		UUID decisionId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();

		ResponseEntity<String> response = post(authorization(decisionId, callId, actionId, "wireFunds"));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("status").asString()).isEqualTo("RECORDED");
		assertThat(json.path("outcome").asString()).isEqualTo("DENY");
		assertThat(json.path("reason").asString()).isEqualTo("UNKNOWN_TOOL");
		assertThat(scopeArray(json, "requiredScopes")).isEmpty();
		assertThat(scopeArray(json, "missingScopes")).isEmpty();

		StoredDecision stored = find(decisionId);
		assertThat(stored.outcome()).isEqualTo("DENY");
		assertThat(stored.reason()).isEqualTo("UNKNOWN_TOOL");
		assertThat(stored.toolName()).isEqualTo("wireFunds");
		assertThat(stored.requiredScopes()).isEmpty();
		assertThat(stored.missingScopes()).isEmpty();
	}

	@Test
	void sameDecisionIdAndInputsReturnTheOriginalSnapshot() {
		UUID decisionId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		String body = authorization(decisionId, callId, actionId, "getAvailableBalance");

		ResponseEntity<String> first = post(body);
		StoredDecision stored = find(decisionId);
		ResponseEntity<String> second = post(body);

		assertThat(first.getStatusCode().value()).isEqualTo(201);
		assertThat(second.getStatusCode().value()).as(second.getBody()).isEqualTo(200);
		JsonNode json = jsonMapper.readTree(second.getBody());
		assertThat(json.path("status").asString()).isEqualTo("DUPLICATE");
		assertThat(json.path("message").asString()).isEqualTo(DUPLICATE_MESSAGE);
		assertThat(json.path("outcome").asString()).isEqualTo("DENY");
		assertThat(json.path("reason").asString()).isEqualTo("MISSING_CONSENT");
		assertThat(scopeArray(json, "missingScopes")).containsExactly("balance-inquiry");
		assertThat(json.path("sequenceWatermark").asLong()).isZero();
		assertThat(Instant.parse(json.path("decidedAt").asString())).isEqualTo(stored.decidedAt());
		assertThat(find(decisionId).decidedAt()).isEqualTo(stored.decidedAt());
		assertThat(countByDecision(decisionId)).isEqualTo(1);
	}

	@Test
	void sameDecisionIdWithChangedInputsReturnsConflict() {
		UUID decisionId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		assertThat(post(authorization(decisionId, callId, actionId, "getAvailableBalance")).getStatusCode().value())
				.isEqualTo(201);

		ResponseEntity<String> conflict = post(authorization(
				decisionId, UUID.randomUUID(), UUID.randomUUID(), "getRecordedBalance"));

		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(conflict.getBody()).contains("Decision ID " + decisionId + " is already associated with different content");
		assertThat(conflict.getBody()).doesNotContain("getRecordedBalance", "PSQLException", "safety_decisions");
		StoredDecision stored = find(decisionId);
		assertThat(stored.callId()).isEqualTo(callId);
		assertThat(stored.actionId()).isEqualTo(actionId);
		assertThat(stored.toolName()).isEqualTo("getAvailableBalance");
		assertThat(countByDecision(decisionId)).isEqualTo(1);
	}

	@Test
	void newDecisionIdForTheSameActionEvaluatesConsentAgain() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		UUID firstDecision = UUID.randomUUID();

		ResponseEntity<String> denied = post(authorization(firstDecision, callId, actionId, "getAvailableBalance"));
		assertThat(denied.getStatusCode().value()).as(denied.getBody()).isEqualTo(201);
		Instant decidedAt = find(firstDecision).decidedAt();

		ingestConsent(callId, 8, "balance-inquiry");
		UUID secondDecision = UUID.randomUUID();
		ResponseEntity<String> allowed = post(authorization(secondDecision, callId, actionId, "getAvailableBalance"));

		assertThat(allowed.getStatusCode().value()).as(allowed.getBody()).isEqualTo(201);
		JsonNode json = jsonMapper.readTree(allowed.getBody());
		assertThat(json.path("outcome").asString()).isEqualTo("ALLOW");
		assertThat(json.path("reason").asString()).isEqualTo("CONSENT_SATISFIED");
		assertThat(json.path("sequenceWatermark").asLong()).isEqualTo(8);
		assertThat(json.path("decisionId").asString()).isEqualTo(secondDecision.toString());

		StoredDecision original = find(firstDecision);
		assertThat(original.outcome()).isEqualTo("DENY");
		assertThat(original.reason()).isEqualTo("MISSING_CONSENT");
		assertThat(original.sequenceWatermark()).isZero();
		assertThat(original.decidedAt()).isEqualTo(decidedAt);
		assertThat(countByCall(callId)).isEqualTo(2);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidRequests")
	void rejectsInvalidRequest(String name, String body, String field) {
		ResponseEntity<String> response = post(body);

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(400);
		assertThat(response.getBody()).contains("\"status\":400");
		if (field != null) {
			assertThat(response.getBody()).contains(field);
		}
		assertThat(response.getBody())
				.doesNotContain("PSQLException", "safety_decisions", "org.postgresql", "at com.vigilant");
	}

	@Test
	void emptyCallTimelineRecordsWatermarkZero() {
		UUID decisionId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();

		ResponseEntity<String> response = post(authorization(decisionId, callId, actionId, "getAvailableBalance"));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("sequenceWatermark").asLong()).isZero();
		assertThat(json.path("outcome").asString()).isEqualTo("DENY");
		assertThat(find(decisionId).sequenceWatermark()).isZero();
		assertThat(countEvents(callId)).isZero();
	}

	@Test
	void persistedDecisionStaysUnchangedAfterLaterConsent() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		UUID decisionId = UUID.randomUUID();
		String body = authorization(decisionId, callId, actionId, "getRecordedBalance");

		ResponseEntity<String> recorded = post(body);
		assertThat(recorded.getStatusCode().value()).as(recorded.getBody()).isEqualTo(201);
		StoredDecision before = find(decisionId);
		assertThat(before.outcome()).isEqualTo("DENY");
		assertThat(before.missingScopes()).containsExactly("balance-inquiry", "call-recording");

		ingestConsent(callId, 2, "call-recording");
		ingestConsent(callId, 5, "balance-inquiry");

		ResponseEntity<String> replay = post(body);
		assertThat(replay.getStatusCode().value()).as(replay.getBody()).isEqualTo(200);
		JsonNode json = jsonMapper.readTree(replay.getBody());
		assertThat(json.path("outcome").asString()).isEqualTo("DENY");
		assertThat(json.path("reason").asString()).isEqualTo("MISSING_CONSENT");
		assertThat(scopeArray(json, "requiredScopes")).containsExactly("balance-inquiry", "call-recording");
		assertThat(scopeArray(json, "missingScopes")).containsExactly("balance-inquiry", "call-recording");
		assertThat(json.path("sequenceWatermark").asLong()).isZero();
		assertThat(Instant.parse(json.path("decidedAt").asString())).isEqualTo(before.decidedAt());

		StoredDecision after = find(decisionId);
		assertThat(after).isEqualTo(before);
		assertThat(countByDecision(decisionId)).isEqualTo(1);
	}

	@Test
	@Timeout(60)
	void concurrentRequestsWithTheSameDecisionIdCreateOneRow() throws Exception {
		UUID decisionId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		String body = authorization(decisionId, callId, actionId, "getAvailableBalance");

		List<ResponseEntity<String>> responses = submitConcurrently(12, body);

		long recorded = responses.stream().filter(response -> response.getStatusCode().value() == 201).count();
		long duplicates = responses.stream().filter(response -> response.getStatusCode().value() == 200).count();
		assertThat(recorded).isEqualTo(1);
		assertThat(duplicates).isEqualTo(responses.size() - 1);
		assertThat(countByDecision(decisionId)).isEqualTo(1);

		StoredDecision stored = find(decisionId);
		for (ResponseEntity<String> response : responses) {
			JsonNode json = jsonMapper.readTree(response.getBody());
			assertThat(json.path("outcome").asString()).isEqualTo(stored.outcome());
			assertThat(json.path("reason").asString()).isEqualTo(stored.reason());
			assertThat(json.path("sequenceWatermark").asLong()).isEqualTo(stored.sequenceWatermark());
			assertThat(Instant.parse(json.path("decidedAt").asString())).isEqualTo(stored.decidedAt());
		}
	}

	private void assertRecorded(JsonNode json, UUID decisionId, UUID callId, UUID actionId, String toolName) {
		assertThat(json.path("decisionId").asString()).isEqualTo(decisionId.toString());
		assertThat(json.path("status").asString()).isEqualTo("RECORDED");
		assertThat(json.path("callId").asString()).isEqualTo(callId.toString());
		assertThat(json.path("actionId").asString()).isEqualTo(actionId.toString());
		assertThat(json.path("toolName").asString()).isEqualTo(toolName);
		assertThat(json.path("decidedAt").asString()).isNotBlank();
	}

	private List<String> scopeArray(JsonNode json, String field) {
		List<String> scopes = new ArrayList<>();
		json.path(field).forEach(node -> scopes.add(node.asString()));
		return scopes;
	}

	private void ingestConsent(UUID callId, long sequenceNumber, String scope) {
		UUID eventId = UUID.randomUUID();
		String payload = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "scope": ["%s"],
				  "method": "VERBAL",
				  "policyVersion": "2026-01",
				  "evidenceEventIds": ["%s"]
				}
				""".formatted(UUID.randomUUID(), scope, UUID.randomUUID());
		ResponseEntity<String> response = postEvent(event(eventId, callId, "CONSENT_GRANTED", sequenceNumber, payload));
		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
	}

	private void ingest(UUID callId, String eventType, long sequenceNumber, String payload) {
		ResponseEntity<String> response = postEvent(event(
				UUID.randomUUID(), callId, eventType, sequenceNumber, payload));
		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
	}

	private List<ResponseEntity<String>> submitConcurrently(int threads, String body) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
			for (int index = 0; index < threads; index++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
					return post(body);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<ResponseEntity<String>> responses = new ArrayList<>();
			for (Future<ResponseEntity<String>> future : futures) {
				responses.add(future.get(30, TimeUnit.SECONDS));
			}
			return responses;
		}
		finally {
			pool.shutdownNow();
		}
	}

	private ResponseEntity<String> post(String json) {
		return exchange("/api/v1/safety/authorize", json);
	}

	private ResponseEntity<String> postEvent(String json) {
		return exchange("/api/v1/events", json);
	}

	private ResponseEntity<String> exchange(String path, String json) {
		try {
			return client.post()
					.uri(path)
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

	private StoredDecision find(UUID decisionId) {
		return jdbcClient.sql("""
				SELECT decision_id, call_id, action_id, tool_name, outcome, reason,
				       CAST(required_scopes AS text) AS required_scopes_text,
				       CAST(missing_scopes AS text) AS missing_scopes_text,
				       sequence_watermark, decided_at
				FROM safety_decisions
				WHERE decision_id = :decisionId
				""")
				.param("decisionId", decisionId)
				.query((resultSet, row) -> new StoredDecision(
						resultSet.getObject("decision_id", UUID.class),
						resultSet.getObject("call_id", UUID.class),
						resultSet.getObject("action_id", UUID.class),
						resultSet.getString("tool_name"),
						resultSet.getString("outcome"),
						resultSet.getString("reason"),
						readScopes(resultSet.getString("required_scopes_text")),
						readScopes(resultSet.getString("missing_scopes_text")),
						resultSet.getLong("sequence_watermark"),
						resultSet.getObject("decided_at", OffsetDateTime.class).toInstant()))
				.single();
	}

	private List<String> readScopes(String json) {
		return jsonMapper.readValue(json, new tools.jackson.core.type.TypeReference<List<String>>() {
		});
	}

	private long countByDecision(UUID decisionId) {
		return count("SELECT COUNT(*) FROM safety_decisions WHERE decision_id = :id", decisionId);
	}

	private long countByCall(UUID callId) {
		return count("SELECT COUNT(*) FROM safety_decisions WHERE call_id = :id", callId);
	}

	private long countEvents(UUID callId) {
		return count("SELECT COUNT(*) FROM call_events WHERE call_id = :id", callId);
	}

	private long count(String sql, UUID id) {
		Long count = jdbcClient.sql(sql).param("id", id).query(Long.class).single();
		return count == null ? 0L : count;
	}

	private static Stream<Arguments> invalidRequests() {
		UUID decisionId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		String valid = authorization(decisionId, callId, actionId, "getAvailableBalance");
		return Stream.of(
				Arguments.of("missing fields", "{}", "decisionId"),
				Arguments.of("invalid decision id", valid.replace(decisionId.toString(), "not-a-uuid"), null),
				Arguments.of("invalid call id", valid.replace(callId.toString(), "not-a-uuid"), null),
				Arguments.of("invalid action id", valid.replace(actionId.toString(), "not-a-uuid"), null),
				Arguments.of("blank tool name", authorization(decisionId, callId, actionId, " "), "toolName"),
				Arguments.of("tool name with a space", authorization(decisionId, callId, actionId, "wire funds"), "toolName"),
				Arguments.of("tool name too long", authorization(decisionId, callId, actionId, "T" + "o".repeat(100)), "toolName"),
				Arguments.of("malformed json", "{", null));
	}

	private static String authorization(UUID decisionId, UUID callId, UUID actionId, String toolName) {
		return """
				{
				  "decisionId": "%s",
				  "callId": "%s",
				  "actionId": "%s",
				  "toolName": "%s"
				}
				""".formatted(decisionId, callId, actionId, toolName);
	}

	private static String event(
			UUID eventId,
			UUID callId,
			String eventType,
			long sequenceNumber,
			String payload) {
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

	private record StoredDecision(
			UUID decisionId,
			UUID callId,
			UUID actionId,
			String toolName,
			String outcome,
			String reason,
			List<String> requiredScopes,
			List<String> missingScopes,
			long sequenceWatermark,
			Instant decidedAt
	) {
	}

}
