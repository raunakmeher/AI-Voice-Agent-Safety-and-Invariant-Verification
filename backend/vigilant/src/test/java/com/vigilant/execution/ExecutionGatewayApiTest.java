package com.vigilant.execution;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.vigilant.execution.tool.GetAvailableBalanceExecutor;
import com.vigilant.execution.tool.GetRecordedBalanceExecutor;
import com.vigilant.ingestion.trusted.TrustedConsent;
import com.vigilant.ingestion.trusted.TrustedConsent.Kind;
import com.vigilant.ingestion.trusted.TrustedConsent.Method;
import com.vigilant.ingestion.trusted.TrustedConsentWriter;
import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ExecutionGatewayApiTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private TrustedConsentWriter trustedConsentWriter;

	@Autowired
	private GetAvailableBalanceExecutor balanceExecutor;

	@Autowired
	private GetRecordedBalanceExecutor recordedBalanceExecutor;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void registeredToolWithoutTrustedConsentIsDenied() {
		UUID callId = UUID.randomUUID();
		int before = balanceExecutor.invocations();

		ResponseEntity<String> response = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "getAvailableBalance", "primary");

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(403);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("state").asString()).isEqualTo("DENIED");
		assertThat(json.path("reason").asString()).isEqualTo("MISSING_CONSENT");
		assertThat(json.path("missingScopes")).extracting(JsonNode::asString).containsExactly("balance-inquiry");
		assertThat(json.path("sequenceWatermark").asLong()).isZero();
		assertThat(json.has("resultRef")).isFalse();
		assertThat(balanceExecutor.invocations()).isEqualTo(before);
		assertThat(trustedEvidenceCount(callId)).isZero();
	}

	@Test
	void publicSimulatedConsentDoesNotAuthorizeExecution() {
		UUID callId = UUID.randomUUID();
		postEvent(consentEvent(UUID.randomUUID(), callId, "CONSENT_GRANTED", 2, "balance-inquiry"));
		int before = balanceExecutor.invocations();

		ResponseEntity<String> response = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "getAvailableBalance", "primary");

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(403);
		assertThat(jsonMapper.readTree(response.getBody()).path("reason").asString()).isEqualTo("MISSING_CONSENT");
		assertThat(balanceExecutor.invocations()).isEqualTo(before);
	}

	@Test
	void payloadAdmissionClaimDoesNotAuthorizeExecution() {
		UUID callId = UUID.randomUUID();
		jdbcClient.sql("""
				INSERT INTO call_events (
				    event_id, call_id, customer_reference, event_type, sequence_number, occurred_at, payload, admission
				) VALUES (
				    :eventId, :callId, 'cust-100', 'CONSENT_GRANTED', 1, TIMESTAMP '2026-12-04 10:15:30.123456+00',
				    CAST(:payload AS jsonb), 'PUBLIC'
				)
				""")
				.param("eventId", UUID.randomUUID())
				.param("callId", callId)
				.param("payload", """
						{"schemaVersion":"vigilant.transcript.v1","source":"SIMULATED","scope":["balance-inquiry"],"admission":"TRUSTED_WRITER"}
						""")
				.update();
		int before = balanceExecutor.invocations();

		ResponseEntity<String> response = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "getAvailableBalance", "primary");

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(403);
		assertThat(balanceExecutor.invocations()).isEqualTo(before);
	}

	@Test
	void trustedConsentAllowsSimulatedExecutionAndRecordsEvidence() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		grant(callId, 4, "balance-inquiry");
		int before = balanceExecutor.invocations();

		ResponseEntity<String> response = execute(callId, UUID.randomUUID(), actionId, "getAvailableBalance", "primary");

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("status").asString()).isEqualTo("RECORDED");
		assertThat(json.path("state").asString()).isEqualTo("SUCCEEDED");
		assertThat(json.path("reason").asString()).isEqualTo("CONSENT_SATISFIED");
		assertThat(json.path("requiredScopes")).extracting(JsonNode::asString).containsExactly("balance-inquiry");
		assertThat(json.path("missingScopes")).isEmpty();
		assertThat(json.path("sequenceWatermark").asLong()).isEqualTo(4);
		assertThat(json.path("outcomeCode").asString()).isEqualTo("SIMULATED_OK");
		assertThat(json.path("resultRef").asString()).isEqualTo("sim-balance");
		assertThat(json.path("message").asString()).contains("not a financial transaction");
		assertThat(balanceExecutor.invocations()).isEqualTo(before + 1);
		JsonNode evidence = trustedEvidence(callId);
		assertThat(evidence.path("source").asString()).isEqualTo("EXECUTION_RUNTIME");
		assertThat(evidence.path("evidenceTrust").asString()).isEqualTo("TRUSTED");
		assertThat(evidence.path("status").asString()).isEqualTo("SUCCEEDED");
		assertThat(evidence.path("toolName").asString()).isEqualTo("getAvailableBalance");
		assertThat(evidence.has("accountRef")).isFalse();
		assertThat(evidence.has("balance")).isFalse();
		assertThat(evidence.has("result")).isFalse();
		assertThat(admissionForAction(callId)).isEqualTo("TRUSTED_WRITER");
	}

	@Test
	void partialTrustedConsentDeniesExecution() {
		UUID callId = UUID.randomUUID();
		grant(callId, 1, "call-recording");
		int before = recordedBalanceExecutor.invocations();

		ResponseEntity<String> response = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "getRecordedBalance", "primary");

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(403);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("reason").asString()).isEqualTo("MISSING_CONSENT");
		assertThat(json.path("missingScopes")).extracting(JsonNode::asString).containsExactly("balance-inquiry");
		assertThat(json.path("requiredScopes")).extracting(JsonNode::asString)
				.containsExactly("balance-inquiry", "call-recording");
		assertThat(recordedBalanceExecutor.invocations()).isEqualTo(before);
	}

	@Test
	void trustedRevocationDeniesUntilALaterGrant() {
		UUID callId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		revoke(callId, 2, "balance-inquiry");
		int before = balanceExecutor.invocations();

		ResponseEntity<String> denied = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "getAvailableBalance", "primary");
		grant(callId, 3, "balance-inquiry");
		ResponseEntity<String> allowed = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "getAvailableBalance", "primary");

		assertThat(denied.getStatusCode().value()).as(denied.getBody()).isEqualTo(403);
		assertThat(allowed.getStatusCode().value()).as(allowed.getBody()).isEqualTo(201);
		assertThat(jsonMapper.readTree(allowed.getBody()).path("sequenceWatermark").asLong()).isEqualTo(3);
		assertThat(balanceExecutor.invocations()).isEqualTo(before + 1);
	}

	@Test
	void unknownToolIsDeniedWithoutExecution() {
		UUID callId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		int before = balanceExecutor.invocations();

		ResponseEntity<String> response = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "wireFunds", "primary");

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(403);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("state").asString()).isEqualTo("DENIED");
		assertThat(json.path("reason").asString()).isEqualTo("UNKNOWN_TOOL");
		assertThat(json.path("requiredScopes")).isEmpty();
		assertThat(balanceExecutor.invocations()).isEqualTo(before);
		assertThat(trustedEvidenceCount(callId)).isZero();
	}

	@Test
	void invalidArgumentsAreRejectedBeforeExecution() {
		UUID callId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		UUID executionId = UUID.randomUUID();
		int before = balanceExecutor.invocations();

		ResponseEntity<String> response = post(executeJson(
				executionId, callId, UUID.randomUUID(), "getAvailableBalance", "{\"accountNumber\":\"primary\"}"));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(400);
		assertThat(response.getBody()).contains("arguments.accountNumber");
		assertThat(response.getBody()).doesNotContain("PSQLException");
		assertThat(countExecutions(executionId)).isZero();
		assertThat(balanceExecutor.invocations()).isEqualTo(before);
	}

	@Test
	void failedSimulatedExecutionDoesNotRecordSuccessfulEvidence() {
		UUID callId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		int before = balanceExecutor.invocations();

		ResponseEntity<String> response = execute(callId, UUID.randomUUID(), UUID.randomUUID(), "getAvailableBalance", "savings");

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("state").asString()).isEqualTo("FAILED");
		assertThat(json.path("reason").asString()).isEqualTo("EXECUTION_FAILED");
		assertThat(json.path("outcomeCode").asString()).isEqualTo("UNKNOWN_REFERENCE");
		assertThat(json.has("resultRef")).isFalse();
		assertThat(balanceExecutor.invocations()).isEqualTo(before + 1);
		assertThat(trustedEvidenceCount(callId)).isZero();
	}

	@Test
	void exactDuplicateReturnsTheOriginalResultWithoutAnotherExecution() {
		UUID callId = UUID.randomUUID();
		UUID executionId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		String body = executeJson(executionId, callId, actionId, "getAvailableBalance", "{\"accountRef\":\"primary\"}");
		ResponseEntity<String> first = post(body);
		int afterFirst = balanceExecutor.invocations();
		Instant recordedAt = Instant.parse(jsonMapper.readTree(first.getBody()).path("recordedAt").asString());

		ResponseEntity<String> second = post(body);

		assertThat(first.getStatusCode().value()).isEqualTo(201);
		assertThat(second.getStatusCode().value()).as(second.getBody()).isEqualTo(200);
		JsonNode json = jsonMapper.readTree(second.getBody());
		assertThat(json.path("status").asString()).isEqualTo("DUPLICATE");
		assertThat(json.path("state").asString()).isEqualTo("SUCCEEDED");
		assertThat(json.path("resultRef").asString()).isEqualTo("sim-balance");
		assertThat(Instant.parse(json.path("recordedAt").asString())).isEqualTo(recordedAt);
		assertThat(balanceExecutor.invocations()).isEqualTo(afterFirst);
		assertThat(countExecutions(executionId)).isEqualTo(1);
		assertThat(trustedEvidenceCount(callId)).isEqualTo(1);
	}

	@Test
	void sameExecutionIdWithDifferentParametersConflicts() {
		UUID callId = UUID.randomUUID();
		UUID executionId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry", "call-recording");
		assertThat(execute(callId, executionId, UUID.randomUUID(), "getAvailableBalance", "primary").getStatusCode().value())
				.isEqualTo(201);

		ResponseEntity<String> conflict = execute(callId, executionId, UUID.randomUUID(), "getRecordedBalance", "primary");

		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(conflict.getBody()).contains("different content");
		assertThat(conflict.getBody()).doesNotContain("getRecordedBalance", "PSQLException");
		assertThat(countExecutions(executionId)).isEqualTo(1);
	}

	@Test
	void sameActionCannotExecuteTwiceUnderAnotherExecutionId() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		int before = balanceExecutor.invocations();
		assertThat(execute(callId, UUID.randomUUID(), actionId, "getAvailableBalance", "primary").getStatusCode().value())
				.isEqualTo(201);

		ResponseEntity<String> conflict = execute(callId, UUID.randomUUID(), actionId, "getAvailableBalance", "primary");

		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(conflict.getBody()).contains("Action ID");
		assertThat(balanceExecutor.invocations()).isEqualTo(before + 1);
		assertThat(countActions(callId, actionId)).isEqualTo(1);
	}

	@Test
	void uncertainOutcomeIsNotRetried() {
		UUID callId = UUID.randomUUID();
		UUID executionId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		int before = balanceExecutor.invocations();
		String body = executeJson(executionId, callId, UUID.randomUUID(), "getAvailableBalance", "{\"accountRef\":\"fault\"}");

		ResponseEntity<String> first = post(body);
		ResponseEntity<String> second = post(body);

		assertThat(first.getStatusCode().value()).as(first.getBody()).isEqualTo(201);
		assertThat(jsonMapper.readTree(first.getBody()).path("state").asString()).isEqualTo("OUTCOME_UNKNOWN");
		assertThat(second.getStatusCode().value()).as(second.getBody()).isEqualTo(200);
		assertThat(jsonMapper.readTree(second.getBody()).path("state").asString()).isEqualTo("OUTCOME_UNKNOWN");
		assertThat(balanceExecutor.invocations()).isEqualTo(before + 1);
		assertThat(trustedEvidenceCount(callId)).isZero();
	}

	@Test
	@Timeout(60)
	void concurrentDuplicateExecutionInvokesTheExecutorOnce() throws Exception {
		UUID callId = UUID.randomUUID();
		UUID executionId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		grant(callId, 1, "balance-inquiry");
		String body = executeJson(executionId, callId, actionId, "getAvailableBalance", "{\"accountRef\":\"primary\"}");
		int before = balanceExecutor.invocations();

		List<ResponseEntity<String>> responses = submitConcurrently(8, body);

		long created = responses.stream().filter(response -> response.getStatusCode().value() == 201).count();
		assertThat(created).isEqualTo(1);
		assertThat(responses).allSatisfy(response -> assertThat(response.getStatusCode().value()).isIn(200, 201));
		assertThat(balanceExecutor.invocations()).isEqualTo(before + 1);
		assertThat(countExecutions(executionId)).isEqualTo(1);
		assertThat(state(executionId)).isEqualTo("SUCCEEDED");
	}

	private void grant(UUID callId, long sequenceNumber, String... scopes) {
		trusted(callId, Kind.GRANT, sequenceNumber, scopes);
	}

	private void revoke(UUID callId, long sequenceNumber, String... scopes) {
		trusted(callId, Kind.REVOKE, sequenceNumber, scopes);
	}

	private void trusted(UUID callId, Kind kind, long sequenceNumber, String... scopes) {
		trustedConsentWriter.record(new TrustedConsent(
				UUID.randomUUID(),
				callId,
				"cust-100",
				sequenceNumber,
				Instant.parse(OCCURRED_AT),
				UUID.randomUUID(),
				kind,
				List.of(scopes),
				Method.VERBAL,
				"2026-01",
				List.of(UUID.randomUUID())));
	}

	private ResponseEntity<String> execute(
			UUID callId,
			UUID executionId,
			UUID actionId,
			String toolName,
			String accountRef) {
		return post(executeJson(executionId, callId, actionId, toolName, "{\"accountRef\":\"" + accountRef + "\"}"));
	}

	private List<ResponseEntity<String>> submitConcurrently(int threads, String body) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<ResponseEntity<String>>> futures = new java.util.ArrayList<>();
			for (int index = 0; index < threads; index++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
					return post(body);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<ResponseEntity<String>> responses = new java.util.ArrayList<>();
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
		try {
			return client.post()
					.uri("/api/v1/safety/execute")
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

	private void postEvent(String json) {
		try {
			ResponseEntity<String> response = client.post()
					.uri("/api/v1/events")
					.contentType(MediaType.APPLICATION_JSON)
					.body(json)
					.retrieve()
					.toEntity(String.class);
			assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
		}
		catch (RestClientResponseException exception) {
			throw new AssertionError(exception.getStatusCode() + " " + exception.getResponseBodyAsString(), exception);
		}
	}

	private JsonNode trustedEvidence(UUID callId) {
		String payload = jdbcClient.sql("""
				SELECT CAST(payload AS text)
				FROM call_events
				WHERE call_id = :callId
				  AND event_type = 'TOOL_EXECUTED'
				  AND admission = 'TRUSTED_WRITER'
				""")
				.param("callId", callId)
				.query(String.class)
				.single();
		return jsonMapper.readTree(payload);
	}

	private long trustedEvidenceCount(UUID callId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*)
				FROM call_events
				WHERE call_id = :callId
				  AND event_type = 'TOOL_EXECUTED'
				  AND admission = 'TRUSTED_WRITER'
				""")
				.param("callId", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private String admissionForAction(UUID callId) {
		return jdbcClient.sql("""
				SELECT admission
				FROM call_events
				WHERE call_id = :callId
				  AND event_type = 'TOOL_EXECUTED'
				""")
				.param("callId", callId)
				.query(String.class)
				.single();
	}

	private long countExecutions(UUID executionId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM tool_executions WHERE execution_id = :id")
				.param("id", executionId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long countActions(UUID callId, UUID actionId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM tool_executions
				WHERE call_id = :callId AND action_id = :actionId AND state <> 'DENIED'
				""")
				.param("callId", callId)
				.param("actionId", actionId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private String state(UUID executionId) {
		return jdbcClient.sql("SELECT state FROM tool_executions WHERE execution_id = :id")
				.param("id", executionId)
				.query(String.class)
				.single();
	}

	private static String executeJson(
			UUID executionId,
			UUID callId,
			UUID actionId,
			String toolName,
			String arguments) {
		return """
				{
				  "executionId": "%s",
				  "callId": "%s",
				  "actionId": "%s",
				  "toolName": "%s",
				  "arguments": %s
				}
				""".formatted(executionId, callId, actionId, toolName, arguments);
	}

	private static String consentEvent(
			UUID eventId,
			UUID callId,
			String eventType,
			long sequenceNumber,
			String scope) {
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
