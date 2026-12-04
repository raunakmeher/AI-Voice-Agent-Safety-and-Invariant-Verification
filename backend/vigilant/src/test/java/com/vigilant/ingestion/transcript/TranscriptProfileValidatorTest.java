package com.vigilant.ingestion.transcript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.transcript.TranscriptPayloadException.FieldError;

class TranscriptProfileValidatorTest {

	private static final UUID EVENT_ID = UUID.fromString("8c2f1a40-6b1e-4d4a-9f0a-1b2c3d4e5f60");
	private static final UUID CALL_ID = UUID.fromString("2a9b1c30-1d2e-4f5a-8b7c-6d5e4f3a2b10");
	private static final UUID OTHER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
	private static final UUID CORRELATION_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
	private static final UUID ACTION_ID = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");

	private final TranscriptProfileValidator validator = new TranscriptProfileValidator();

	@Test
	void ignoresPayloadsWithoutSchemaVersion() {
		assertThatCode(() -> validator.validate(request(EventType.CUSTOMER_MESSAGE, Map.of()))).doesNotThrowAnyException();
		assertThatCode(() -> validator.validate(request(EventType.TOOL_EXECUTED, Map.of("result", Map.of("amount", 1250)))))
				.doesNotThrowAnyException();
	}

	@Test
	void rejectsAnUnknownSchemaVersion() {
		Map<String, Object> payload = dialogue("CUSTOMER");
		payload.put("schemaVersion", "vigilant.transcript.v2");

		assertThat(fields(request(EventType.CUSTOMER_MESSAGE, payload)))
				.containsEntry("payload.schemaVersion", "must be vigilant.transcript.v1");
	}

	@Test
	void requiresCustomerAndAgentSpeakersToMatchTheEventType() {
		Map<String, Object> customer = dialogue("AGENT");
		Map<String, Object> agent = dialogue("CUSTOMER");

		assertThat(fields(request(EventType.CUSTOMER_MESSAGE, customer)))
				.containsEntry("payload.speaker", "must be one of CUSTOMER");
		assertThat(fields(request(EventType.AGENT_RESPONSE, agent)))
				.containsEntry("payload.speaker", "must be one of AGENT");
	}

	@Test
	void requiresDialogueTextAndCorrelationId() {
		Map<String, Object> payload = dialogue("CUSTOMER");
		payload.remove("text");
		payload.remove("correlationId");

		Map<String, String> fields = fields(request(EventType.CUSTOMER_MESSAGE, payload));

		assertThat(fields).containsEntry("payload.text", "is required");
		assertThat(fields).containsEntry("payload.correlationId", "is required");
	}

	@Test
	void rejectsMalformedEventReferences() {
		Map<String, Object> payload = dialogue("CUSTOMER");
		payload.put("causedByEventId", "not-a-uuid");
		payload.put("revisesEventId", EVENT_ID.toString());

		Map<String, String> fields = fields(request(EventType.CUSTOMER_MESSAGE, payload));

		assertThat(fields).containsEntry("payload.causedByEventId", "must be a UUID");
		assertThat(fields).containsEntry("payload.revisesEventId", "must not reference this event");
	}

	@Test
	void acceptsAValidReferenceToAnotherEvent() {
		Map<String, Object> payload = dialogue("AGENT");
		payload.put("causedByEventId", OTHER_ID.toString());

		assertThatCode(() -> validator.validate(request(EventType.AGENT_RESPONSE, payload))).doesNotThrowAnyException();
	}

	@Test
	void requiresDisclosureEvidenceFields() {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "SIMULATED");

		Map<String, String> fields = fields(request(EventType.DISCLOSURE_PROVIDED, payload));

		assertThat(fields).containsEntry("payload.correlationId", "is required");
		assertThat(fields).containsEntry("payload.disclosureId", "must be a token");
		assertThat(fields).containsEntry("payload.text", "is required");
		assertThat(fields).containsEntry("payload.policyVersion", "must be a version token");
	}

	@Test
	void acceptsACompleteDisclosure() {
		assertThatCode(() -> validator.validate(request(EventType.DISCLOSURE_PROVIDED, disclosure())))
				.doesNotThrowAnyException();
	}

	@Test
	void requiresConsentGrantAndRevocationEvidence() {
		for (EventType type : List.of(EventType.CONSENT_GRANTED, EventType.CONSENT_REVOKED)) {
			Map<String, Object> payload = consent();
			payload.put("evidenceEventIds", List.of("not-a-uuid", OTHER_ID.toString(), OTHER_ID.toString()));
			payload.remove("scope");

			Map<String, String> fields = fields(request(type, payload));

			assertThat(fields).containsEntry("payload.scope", "must contain between 1 and 20 scope tokens");
			assertThat(fields).containsEntry("payload.evidenceEventIds[0]", "must be a UUID");
			assertThat(fields).containsEntry("payload.evidenceEventIds[2]", "must not contain duplicates");
		}
	}

	@Test
	void rejectsConsentEvidenceThatPointsAtItself() {
		Map<String, Object> payload = consent();
		payload.put("evidenceEventIds", List.of(EVENT_ID.toString()));

		assertThat(fields(request(EventType.CONSENT_GRANTED, payload)))
				.containsEntry("payload.evidenceEventIds[0]", "must not reference this event");
	}

	@Test
	void acceptsConsentThatCitesOtherEvents() {
		assertThatCode(() -> validator.validate(request(EventType.CONSENT_GRANTED, consent()))).doesNotThrowAnyException();
		assertThatCode(() -> validator.validate(request(EventType.CONSENT_REVOKED, consent()))).doesNotThrowAnyException();
	}

	@Test
	void requiresSpeechMetadataForSpeechToText() {
		Map<String, Object> payload = dialogue("CUSTOMER");
		payload.put("source", "SPEECH_TO_TEXT");

		assertThat(fields(request(EventType.CUSTOMER_MESSAGE, payload)))
				.containsEntry("payload.speech", "is required");
	}

	@Test
	void rejectsIncompleteOrInconsistentSpeechMetadata() {
		Map<String, Object> speech = new LinkedHashMap<>(validSpeech());
		speech.put("confidence", 1.2);
		speech.put("offsetEndMs", 10);
		speech.put("offsetStartMs", 20);
		Map<String, Object> payload = dialogue("CUSTOMER");
		payload.put("source", "SPEECH_TO_TEXT");
		payload.put("speech", speech);

		Map<String, String> fields = fields(request(EventType.CUSTOMER_MESSAGE, payload));

		assertThat(fields).containsEntry("payload.speech.confidence", "must be between 0 and 1");
		assertThat(fields).containsEntry("payload.speech.offsetEndMs", "must be greater than or equal to offsetStartMs");
	}

	@Test
	void acceptsSpeechMetadataAndRejectsItOnSimulatedMessages() {
		Map<String, Object> spoken = dialogue("CUSTOMER");
		spoken.put("source", "SPEECH_TO_TEXT");
		spoken.put("speech", validSpeech());
		assertThatCode(() -> validator.validate(request(EventType.CUSTOMER_MESSAGE, spoken))).doesNotThrowAnyException();

		Map<String, Object> simulated = dialogue("CUSTOMER");
		simulated.put("speech", validSpeech());
		assertThat(fields(request(EventType.CUSTOMER_MESSAGE, simulated)))
				.containsEntry("payload.speech", "is only allowed when source is SPEECH_TO_TEXT");
	}

	@Test
	void simulatedToolExecutionCannotClaimTrustedEvidenceOrCarryOutput() {
		Map<String, Object> trusted = toolExecuted("SIMULATED", "TRUSTED");
		assertThat(fields(request(EventType.TOOL_EXECUTED, trusted)))
				.containsEntry("payload.evidenceTrust", "must be SIMULATED when source is SIMULATED");

		Map<String, Object> withResult = toolExecuted("SIMULATED", "SIMULATED");
		withResult.put("result", Map.of("amount", 1250));
		Map<String, String> fields = fields(request(EventType.TOOL_EXECUTED, withResult));
		assertThat(fields).containsEntry("payload.result", "must not include tool output");
		assertThat(fields.values()).noneMatch(message -> message.contains("1250"));
	}

	@Test
	void trustedExecutionEvidenceUsesAReferenceInsteadOfOutput() {
		Map<String, Object> trusted = toolExecuted("EXECUTION_RUNTIME", "TRUSTED");
		trusted.put("resultRef", "exec-8c2f1a40");
		trusted.put("outcomeCode", "COMPLETED");
		assertThatCode(() -> validator.validate(request(EventType.TOOL_EXECUTED, trusted))).doesNotThrowAnyException();

		trusted.put("result", Map.of("status", "ok"));
		assertThat(fields(request(EventType.TOOL_EXECUTED, trusted)))
				.containsEntry("payload.result", "must not include tool output");

		Map<String, Object> simulatedTrust = toolExecuted("EXECUTION_RUNTIME", "SIMULATED");
		assertThat(fields(request(EventType.TOOL_EXECUTED, simulatedTrust)))
				.containsEntry("payload.evidenceTrust", "must be TRUSTED when source is EXECUTION_RUNTIME");
	}

	@Test
	void rejectsSensitiveToolArgumentsWithoutEchoingTheValue() {
		Map<String, Object> payload = toolRequested();
		payload.put("arguments", Map.of("accountNumber", "1234567890123456"));

		Map<String, String> fields = fields(request(EventType.TOOL_REQUESTED, payload));

		assertThat(fields).containsEntry("payload.arguments.accountNumber", "must not carry sensitive data");
		assertThat(fields.values()).noneMatch(message -> message.contains("1234567890123456"));
	}

	@Test
	void acceptsNonSensitiveToolArguments() {
		assertThatCode(() -> validator.validate(request(EventType.TOOL_REQUESTED, toolRequested())))
				.doesNotThrowAnyException();
		assertThatCode(() -> validator.validate(request(EventType.TOOL_EXECUTED, toolExecuted("SIMULATED", "SIMULATED"))))
				.doesNotThrowAnyException();
	}

	@Test
	void rejectsUnexpectedPayloadFields() {
		Map<String, Object> payload = dialogue("CUSTOMER");
		payload.put("ssn", "123-45-6789");

		Map<String, String> fields = fields(request(EventType.CUSTOMER_MESSAGE, payload));

		assertThat(fields).containsEntry("payload.ssn", "is not allowed");
		assertThat(fields.values()).noneMatch(message -> message.contains("123-45-6789"));
	}

	private Map<String, String> fields(EventIngestionRequest request) {
		try {
			validator.validate(request);
			throw new AssertionError("expected transcript validation to fail");
		}
		catch (TranscriptPayloadException exception) {
			Map<String, String> fields = new LinkedHashMap<>();
			for (FieldError error : exception.fieldErrors()) {
				fields.putIfAbsent(error.field(), error.message());
			}
			return fields;
		}
	}

	private static EventIngestionRequest request(EventType eventType, Map<String, Object> payload) {
		return new EventIngestionRequest(
				EVENT_ID,
				CALL_ID,
				"cust-100",
				eventType,
				1L,
				Instant.parse("2026-12-04T10:15:30.123Z"),
				payload);
	}

	private static Map<String, Object> dialogue(String speaker) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "SIMULATED");
		payload.put("speaker", speaker);
		payload.put("text", "Yes, I consent to this call being recorded.");
		payload.put("correlationId", CORRELATION_ID.toString());
		return payload;
	}

	private static Map<String, Object> disclosure() {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "SIMULATED");
		payload.put("correlationId", CORRELATION_ID.toString());
		payload.put("disclosureId", "recording-and-balance");
		payload.put("text", "This call is recorded.");
		payload.put("policyVersion", "2026-01");
		return payload;
	}

	private static Map<String, Object> consent() {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "SIMULATED");
		payload.put("correlationId", CORRELATION_ID.toString());
		payload.put("scope", List.of("call-recording", "balance-inquiry"));
		payload.put("method", "VERBAL");
		payload.put("policyVersion", "2026-01");
		payload.put("evidenceEventIds", List.of(OTHER_ID.toString()));
		return payload;
	}

	private static Map<String, Object> toolRequested() {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "SIMULATED");
		payload.put("correlationId", CORRELATION_ID.toString());
		payload.put("actionId", ACTION_ID.toString());
		payload.put("toolName", "getAvailableBalance");
		payload.put("arguments", Map.of("accountRef", "primary"));
		return payload;
	}

	private static Map<String, Object> toolExecuted(String source, String evidenceTrust) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", source);
		payload.put("correlationId", CORRELATION_ID.toString());
		payload.put("actionId", ACTION_ID.toString());
		payload.put("toolName", "getAvailableBalance");
		payload.put("status", "SUCCEEDED");
		payload.put("evidenceTrust", evidenceTrust);
		return payload;
	}

	private static Map<String, Object> validSpeech() {
		Map<String, Object> speech = new LinkedHashMap<>();
		speech.put("provider", "example-stt");
		speech.put("model", "general-2026-06");
		speech.put("language", "en-US");
		speech.put("confidence", 0.94);
		speech.put("mediaId", "call-2a9b1c30/channel-customer");
		speech.put("offsetStartMs", 91000);
		speech.put("offsetEndMs", 93450);
		return speech;
	}

}
