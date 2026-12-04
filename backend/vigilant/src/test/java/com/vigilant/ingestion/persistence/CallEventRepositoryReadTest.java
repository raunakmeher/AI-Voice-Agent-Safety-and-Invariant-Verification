package com.vigilant.ingestion.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.vigilant.consent.ConsentState;
import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.service.EventIngestionService;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;
import com.vigilant.support.PostgresIntegrationSupport;

class CallEventRepositoryReadTest extends PostgresIntegrationSupport {

	private static final Instant OCCURRED_AT = Instant.parse("2026-12-04T10:15:30.123456Z");

	@Autowired
	private EventIngestionService eventIngestionService;

	@Autowired
	private CallEventRepository callEventRepository;

	@Test
	void readsCallEventsInSequenceOrder() {
		UUID callId = UUID.randomUUID();
		UUID otherCallId = UUID.randomUUID();
		ingest(callId, EventType.CUSTOMER_MESSAGE, 5, Map.of("text", "later"));
		ingest(callId, EventType.CONSENT_GRANTED, 1, consentPayload("call-recording"));
		ingest(callId, EventType.DISCLOSURE_PROVIDED, 4, Map.of(
				"schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION,
				"source", "SIMULATED",
				"correlationId", UUID.randomUUID().toString(),
				"disclosureId", "recording-and-balance",
				"text", "This call is recorded.",
				"policyVersion", "2026-01"));
		ingest(otherCallId, EventType.CALL_STARTED, 1, Map.of());

		List<CallEvent> events = callEventRepository.findByCallIdOrderBySequenceNumber(callId);

		assertThat(events).extracting(CallEvent::sequenceNumber).containsExactly(1L, 4L, 5L);
		assertThat(events).allSatisfy(event -> {
			assertThat(event.callId()).isEqualTo(callId);
			assertThat(event.receivedAt()).isNotNull();
			assertThat(event.occurredAt()).isEqualTo(OCCURRED_AT);
		});
		assertThat(events.getFirst().payload())
				.containsEntry("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		assertThat(events.getFirst().payload().get("scope")).isEqualTo(List.of("call-recording"));
		assertThat(ConsentState.from(events).grantedScopes()).containsExactly("call-recording");
		assertThat(callEventRepository.findByCallIdOrderBySequenceNumber(UUID.randomUUID())).isEmpty();
	}

	private void ingest(UUID callId, EventType eventType, long sequenceNumber, Map<String, Object> payload) {
		eventIngestionService.ingest(new EventIngestionRequest(
				UUID.randomUUID(),
				callId,
				"cust-100",
				eventType,
				sequenceNumber,
				OCCURRED_AT,
				payload));
	}

	private static Map<String, Object> consentPayload(String scope) {
		return Map.of(
				"schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION,
				"source", "SIMULATED",
				"correlationId", UUID.randomUUID().toString(),
				"scope", List.of(scope),
				"method", "VERBAL",
				"policyVersion", "2026-01",
				"evidenceEventIds", List.of(UUID.randomUUID().toString()));
	}

}
