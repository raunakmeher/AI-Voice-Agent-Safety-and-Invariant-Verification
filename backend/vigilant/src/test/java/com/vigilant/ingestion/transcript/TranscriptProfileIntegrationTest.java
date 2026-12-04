package com.vigilant.ingestion.transcript;

import static org.assertj.core.api.Assertions.assertThat;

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

import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TranscriptProfileIntegrationTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
	}

	@Test
	void legacyEmptyPayloadRemainsAccepted() {
		UUID eventId = UUID.randomUUID();
		ResponseEntity<String> response = post(event(eventId, UUID.randomUUID(), "CUSTOMER_MESSAGE", 1, "{}"));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
		assertThat(count(eventId)).isEqualTo(1);
	}

	@Test
	void legacyPayloadWithoutSchemaVersionRemainsAccepted() {
		UUID eventId = UUID.randomUUID();
		String payload = "{\"text\":\"hello\",\"speaker\":\"CUSTOMER\"}";

		ResponseEntity<String> response = post(event(eventId, UUID.randomUUID(), "AGENT_RESPONSE", 1, payload));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
	}

	@Test
	void malformedTranscriptProfileReturnsTheValidationErrorShape() {
		UUID eventId = UUID.randomUUID();
		String payload = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "speaker": "AGENT",
				  "text": "Hello",
				  "correlationId": "not-a-uuid"
				}
				""";

		ResponseEntity<String> response = post(event(eventId, UUID.randomUUID(), "CUSTOMER_MESSAGE", 1, payload));

		assertThat(response.getStatusCode().value()).isEqualTo(400);
		JsonNode body = jsonMapper.readTree(response.getBody());
		assertThat(body.path("status").asInt()).isEqualTo(400);
		assertThat(body.path("error").asString()).isEqualTo("Bad Request");
		assertThat(body.path("message").asString()).isEqualTo("Validation failed");
		assertThat(body.path("path").asString()).isEqualTo("/api/v1/events");
		assertThat(body.path("fieldErrors").toString()).contains("payload.speaker", "payload.correlationId");
		assertThat(response.getBody()).doesNotContain("PSQLException", "not-a-uuid");
		assertThat(count(eventId)).isZero();
	}

	@Test
	void acceptsACallWithUniqueSequenceNumbers() {
		UUID callId = UUID.randomUUID();
		UUID started = UUID.randomUUID();
		UUID disclosure = UUID.randomUUID();
		UUID customerConsent = UUID.randomUUID();
		UUID consent = UUID.randomUUID();
		UUID question = UUID.randomUUID();
		UUID toolRequest = UUID.randomUUID();
		UUID toolExecution = UUID.randomUUID();
		UUID agentReply = UUID.randomUUID();
		UUID ended = UUID.randomUUID();
		String correlation = UUID.randomUUID().toString();
		String actionId = UUID.randomUUID().toString();

		assertAccepted(event(started, callId, "CALL_STARTED", 1, """
				{"schemaVersion":"vigilant.transcript.v1","source":"SIMULATED","channel":"VOICE_SIMULATION"}
				"""));
		assertAccepted(event(disclosure, callId, "DISCLOSURE_PROVIDED", 2, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "disclosureId": "recording-and-balance",
				  "text": "This call is recorded.",
				  "policyVersion": "2026-01"
				}
				""".formatted(correlation)));
		assertAccepted(event(customerConsent, callId, "CUSTOMER_MESSAGE", 3, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "speaker": "CUSTOMER",
				  "text": "Yes, I consent to this call being recorded.",
				  "correlationId": "%s"
				}
				""".formatted(correlation)));
		assertAccepted(event(consent, callId, "CONSENT_GRANTED", 4, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "scope": ["call-recording"],
				  "method": "VERBAL",
				  "policyVersion": "2026-01",
				  "evidenceEventIds": ["%s", "%s"]
				}
				""".formatted(correlation, disclosure, customerConsent)));
		assertAccepted(event(question, callId, "CUSTOMER_MESSAGE", 5, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "speaker": "CUSTOMER",
				  "text": "Please look up my account.",
				  "correlationId": "%s"
				}
				""".formatted(correlation)));
		assertAccepted(event(toolRequest, callId, "TOOL_REQUESTED", 6, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "causedByEventId": "%s",
				  "actionId": "%s",
				  "toolName": "getAvailableBalance",
				  "arguments": {"accountRef": "primary"}
				}
				""".formatted(correlation, question, actionId)));
		assertAccepted(event(toolExecution, callId, "TOOL_EXECUTED", 7, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "causedByEventId": "%s",
				  "actionId": "%s",
				  "toolName": "getAvailableBalance",
				  "status": "SUCCEEDED",
				  "evidenceTrust": "SIMULATED"
				}
				""".formatted(correlation, toolRequest, actionId)));
		assertAccepted(event(agentReply, callId, "AGENT_RESPONSE", 8, """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "speaker": "AGENT",
				  "text": "I have submitted that request.",
				  "correlationId": "%s",
				  "causedByEventId": "%s"
				}
				""".formatted(correlation, question)));
		assertAccepted(event(ended, callId, "CALL_ENDED", 9, """
				{"schemaVersion":"vigilant.transcript.v1","source":"SIMULATED","reason":"COMPLETED"}
				"""));

		assertThat(countByCall(callId)).isEqualTo(9);
	}

	@Test
	void unknownCausedByEventIdIsStillAccepted() {
		UUID eventId = UUID.randomUUID();
		String payload = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "speaker": "AGENT",
				  "text": "I have submitted that request.",
				  "correlationId": "%s",
				  "causedByEventId": "%s"
				}
				""".formatted(UUID.randomUUID(), UUID.randomUUID());

		ResponseEntity<String> response = post(event(eventId, UUID.randomUUID(), "AGENT_RESPONSE", 1, payload));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
	}

	@Test
	void speechToTextMetadataIsAcceptedAndRequired() {
		UUID callId = UUID.randomUUID();
		String missingSpeech = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SPEECH_TO_TEXT",
				  "speaker": "CUSTOMER",
				  "text": "Yes, I consent.",
				  "correlationId": "%s"
				}
				""".formatted(UUID.randomUUID());
		ResponseEntity<String> rejected = post(event(UUID.randomUUID(), callId, "CUSTOMER_MESSAGE", 1, missingSpeech));
		assertThat(rejected.getStatusCode().value()).isEqualTo(400);
		assertThat(rejected.getBody()).contains("payload.speech");

		String withSpeech = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SPEECH_TO_TEXT",
				  "speaker": "CUSTOMER",
				  "text": "Yes, I consent.",
				  "correlationId": "%s",
				  "speech": {
				    "provider": "example-stt",
				    "model": "general-2026-06",
				    "language": "en-US",
				    "confidence": 0.94,
				    "mediaId": "call-media/customer",
				    "offsetStartMs": 91000,
				    "offsetEndMs": 93450
				  }
				}
				""".formatted(UUID.randomUUID());
		ResponseEntity<String> accepted = post(event(UUID.randomUUID(), callId, "CUSTOMER_MESSAGE", 2, withSpeech));
		assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
	}

	@Test
	void identicalTranscriptRetryStaysIdempotentAndAChangedPayloadConflicts() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String payload = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "speaker": "CUSTOMER",
				  "text": "Please look up my account.",
				  "correlationId": "%s"
				}
				""".formatted(UUID.randomUUID());
		String body = event(eventId, callId, "CUSTOMER_MESSAGE", 1, payload);

		assertThat(post(body).getStatusCode().value()).isEqualTo(202);
		ResponseEntity<String> duplicate = post(body);
		assertThat(duplicate.getStatusCode().value()).as(duplicate.getBody()).isEqualTo(200);
		assertThat(jsonMapper.readTree(duplicate.getBody()).path("status").asString()).isEqualTo("DUPLICATE");

		String changed = body.replace("Please look up my account.", "A different utterance.");
		ResponseEntity<String> conflict = post(changed);
		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(count(eventId)).isEqualTo(1);
	}

	@Test
	void disclosureMissingPolicyVersionIsRejected() {
		String payload = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "correlationId": "%s",
				  "disclosureId": "recording-and-balance",
				  "text": "This call is recorded."
				}
				""".formatted(UUID.randomUUID());

		ResponseEntity<String> response = post(event(UUID.randomUUID(), UUID.randomUUID(), "DISCLOSURE_PROVIDED", 1, payload));

		assertThat(response.getStatusCode().value()).isEqualTo(400);
		assertThat(response.getBody()).contains("payload.policyVersion");
	}

	private void assertAccepted(String body) {
		ResponseEntity<String> response = post(body);
		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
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

	private long count(UUID eventId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM call_events WHERE event_id = :id")
				.param("id", eventId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long countByCall(UUID callId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM call_events WHERE call_id = :id")
				.param("id", callId)
				.query(Long.class)
				.single();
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
				""".formatted(eventId, callId, eventType, sequenceNumber, OCCURRED_AT, payload.trim());
	}

}
