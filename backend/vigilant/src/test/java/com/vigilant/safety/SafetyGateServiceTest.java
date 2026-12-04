package com.vigilant.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.vigilant.consent.ToolConsentPolicy;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;
import com.vigilant.safety.SafetyDecision.Outcome;
import com.vigilant.safety.SafetyDecision.Reason;

class SafetyGateServiceTest {

	private static final UUID CALL_ID = UUID.fromString("2a9b1c30-1d2e-4f5a-8b7c-6d5e4f3a2b10");
	private static final UUID ACTION_ID = UUID.fromString("6f1e0d2c-3b4a-5968-8776-554433221100");
	private static final Instant OCCURRED_AT = Instant.parse("2026-12-04T10:15:30.123Z");

	private CallEventRepository repository;
	private SafetyGateService service;

	@BeforeEach
	void setUp() {
		repository = mock(CallEventRepository.class);
		service = new SafetyGateService(repository, ToolConsentPolicy.illustrative());
	}

	@Test
	void knownToolWithEveryRequiredScopeIsAllowed() {
		SafetyDecision decision = authorize(List.of(grant(1, "balance-inquiry")), "getAvailableBalance");

		assertThat(decision.outcome()).isEqualTo(Outcome.ALLOW);
		assertThat(decision.reason()).isEqualTo(Reason.CONSENT_SATISFIED);
		assertThat(decision.requiredScopes()).containsExactly("balance-inquiry");
		assertThat(decision.missingScopes()).isEmpty();
		assertThat(decision.sequenceWatermark()).isEqualTo(1);
	}

	@Test
	void knownToolWithNoConsentIsDenied() {
		SafetyDecision decision = authorize(List.of(grant(4, "account-access")), "getAvailableBalance");

		assertThat(decision.outcome()).isEqualTo(Outcome.DENY);
		assertThat(decision.reason()).isEqualTo(Reason.MISSING_CONSENT);
		assertThat(decision.requiredScopes()).containsExactly("balance-inquiry");
		assertThat(decision.missingScopes()).containsExactly("balance-inquiry");
	}

	@Test
	void missingOneOfSeveralRequiredScopesNamesThatScope() {
		SafetyDecision decision = authorize(List.of(grant(3, "call-recording")), "getRecordedBalance");

		assertThat(decision.outcome()).isEqualTo(Outcome.DENY);
		assertThat(decision.reason()).isEqualTo(Reason.MISSING_CONSENT);
		assertThat(decision.requiredScopes()).containsExactlyInAnyOrder("call-recording", "balance-inquiry");
		assertThat(decision.missingScopes()).containsExactly("balance-inquiry");
		assertThatThrownBy(() -> decision.missingScopes().add("call-recording"))
				.isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void unknownToolIsDenied() {
		SafetyDecision decision = authorize(List.of(grant(5, "balance-inquiry")), "wireFunds");

		assertThat(decision.outcome()).isEqualTo(Outcome.DENY);
		assertThat(decision.reason()).isEqualTo(Reason.UNKNOWN_TOOL);
		assertThat(decision.requiredScopes()).isEmpty();
		assertThat(decision.missingScopes()).isEmpty();
		assertThat(decision.sequenceWatermark()).isEqualTo(5);
	}

	@Test
	void emptyTimelineUsesWatermarkZero() {
		SafetyDecision decision = authorize(List.of(), "getAvailableBalance");

		assertThat(decision.sequenceWatermark()).isZero();
		assertThat(decision.outcome()).isEqualTo(Outcome.DENY);
		assertThat(decision.reason()).isEqualTo(Reason.MISSING_CONSENT);
		assertThat(decision.missingScopes()).containsExactly("balance-inquiry");
	}

	@Test
	void watermarkIsTheHighestSequenceNumber() {
		SafetyDecision decision = authorize(List.of(
				grant(2, "balance-inquiry"),
				event(EventType.TOOL_REQUESTED, 7, profile(Map.of("toolName", "getAvailableBalance"))),
				event(EventType.CUSTOMER_MESSAGE, 11, profile(Map.of("text", "What is my balance?")))),
				"getAvailableBalance");

		assertThat(decision.outcome()).isEqualTo(Outcome.ALLOW);
		assertThat(decision.sequenceWatermark()).isEqualTo(11);
	}

	@Test
	void revokedScopeIsDenied() {
		SafetyDecision decision = authorize(List.of(
				grant(1, "balance-inquiry"),
				revoke(2, "balance-inquiry")),
				"getAvailableBalance");

		assertThat(decision.outcome()).isEqualTo(Outcome.DENY);
		assertThat(decision.reason()).isEqualTo(Reason.MISSING_CONSENT);
		assertThat(decision.missingScopes()).containsExactly("balance-inquiry");
		assertThat(decision.sequenceWatermark()).isEqualTo(2);
	}

	@Test
	void laterGrantRestoresARevokedScope() {
		SafetyDecision decision = authorize(List.of(
				grant(1, "call-recording", "balance-inquiry"),
				revoke(2, "balance-inquiry"),
				grant(6, "balance-inquiry")),
				"getRecordedBalance");

		assertThat(decision.outcome()).isEqualTo(Outcome.ALLOW);
		assertThat(decision.reason()).isEqualTo(Reason.CONSENT_SATISFIED);
		assertThat(decision.requiredScopes()).containsExactlyInAnyOrder("call-recording", "balance-inquiry");
		assertThat(decision.missingScopes()).isEmpty();
		assertThat(decision.sequenceWatermark()).isEqualTo(6);
	}

	@Test
	void toolExecutionIsNotConsentAndTheEventLogIsUnchanged() {
		List<CallEvent> events = new ArrayList<>(List.of(
				event(EventType.TOOL_EXECUTED, 4, profile(Map.of(
						"toolName", "getAvailableBalance",
						"scope", List.of("balance-inquiry"))))));
		List<CallEvent> before = List.copyOf(events);

		SafetyDecision decision = authorize(events, "getAvailableBalance");

		assertThat(decision.outcome()).isEqualTo(Outcome.DENY);
		assertThat(decision.reason()).isEqualTo(Reason.MISSING_CONSENT);
		assertThat(decision.missingScopes()).containsExactly("balance-inquiry");
		assertThat(events).containsExactlyElementsOf(before);
	}

	private SafetyDecision authorize(List<CallEvent> events, String toolName) {
		when(repository.findByCallIdOrderBySequenceNumber(CALL_ID)).thenReturn(events);
		SafetyDecision decision = service.authorize(CALL_ID, ACTION_ID, toolName);
		assertThat(decision.callId()).isEqualTo(CALL_ID);
		assertThat(decision.actionId()).isEqualTo(ACTION_ID);
		assertThat(decision.toolName()).isEqualTo(toolName);
		verify(repository).findByCallIdOrderBySequenceNumber(CALL_ID);
		verifyNoMoreInteractions(repository);
		return decision;
	}

	private static CallEvent grant(long sequenceNumber, String... scopes) {
		return event(EventType.CONSENT_GRANTED, sequenceNumber, profile(Map.of("scope", List.of(scopes))));
	}

	private static CallEvent revoke(long sequenceNumber, String... scopes) {
		return event(EventType.CONSENT_REVOKED, sequenceNumber, profile(Map.of("scope", List.of(scopes))));
	}

	private static Map<String, Object> profile(Map<String, Object> fields) {
		LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.putAll(fields);
		return payload;
	}

	private static CallEvent event(EventType eventType, long sequenceNumber, Map<String, Object> payload) {
		return new CallEvent(
				UUID.randomUUID(),
				CALL_ID,
				"cust-100",
				eventType,
				sequenceNumber,
				OCCURRED_AT,
				payload,
				OCCURRED_AT.plusSeconds(sequenceNumber));
	}

}
