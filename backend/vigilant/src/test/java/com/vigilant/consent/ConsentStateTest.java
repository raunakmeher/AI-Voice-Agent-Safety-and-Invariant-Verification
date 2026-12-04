package com.vigilant.consent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;

class ConsentStateTest {

	private static final UUID CALL_ID = UUID.fromString("2a9b1c30-1d2e-4f5a-8b7c-6d5e4f3a2b10");
	private static final Instant OCCURRED_AT = Instant.parse("2026-12-04T10:15:30.123Z");

	@Test
	void grantAddsOneScope() {
		ConsentState state = ConsentState.from(List.of(grant(1, "call-recording")));

		assertThat(state.grantedScopes()).containsExactly("call-recording");
	}

	@Test
	void grantAddsMultipleScopes() {
		ConsentState state = ConsentState.from(List.of(grant(1, "call-recording", "balance-inquiry")));

		assertThat(state.grantedScopes()).containsExactlyInAnyOrder("call-recording", "balance-inquiry");
	}

	@Test
	void revocationRemovesOnlyTheSpecifiedScopes() {
		ConsentState state = ConsentState.from(List.of(
				grant(1, "call-recording", "balance-inquiry"),
				revoke(2, "call-recording")));

		assertThat(state.grantedScopes()).containsExactly("balance-inquiry");
	}

	@Test
	void laterGrantRestoresARevokedScope() {
		ConsentState state = ConsentState.from(List.of(
				grant(1, "call-recording"),
				revoke(2, "call-recording"),
				grant(3, "call-recording")));

		assertThat(state.grantedScopes()).containsExactly("call-recording");
	}

	@Test
	void sequenceOrderIsUsedWhenTheInputListIsUnordered() {
		ConsentState state = ConsentState.from(List.of(
				revoke(2, "call-recording"),
				grant(3, "balance-inquiry"),
				grant(1, "call-recording")));

		assertThat(state.grantedScopes()).containsExactly("balance-inquiry");
	}

	@Test
	void sequenceGapsDoNotAffectEvaluation() {
		ConsentState state = ConsentState.from(List.of(
				grant(1, "call-recording"),
				revoke(10, "call-recording"),
				grant(25, "balance-inquiry")));

		assertThat(state.grantedScopes()).containsExactly("balance-inquiry");
	}

	@Test
	void legacyConsentEventsGrantNothing() {
		CallEvent unversionedGrant = consent(EventType.CONSENT_GRANTED, 1, Map.of("scope", List.of("call-recording")));
		CallEvent emptyGrant = consent(EventType.CONSENT_GRANTED, 2, Map.of());
		CallEvent otherVersion = consent(EventType.CONSENT_GRANTED, 3, Map.of(
				"schemaVersion", "vigilant.transcript.v2",
				"scope", List.of("balance-inquiry")));
		CallEvent unversionedRevoke = consent(EventType.CONSENT_REVOKED, 5, Map.of("scope", List.of("account-access")));
		CallEvent revokeWithoutScope = consent(EventType.CONSENT_REVOKED, 6, Map.of(
				"schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION));

		ConsentState state = ConsentState.from(List.of(
				unversionedGrant,
				emptyGrant,
				otherVersion,
				grant(4, "account-access"),
				unversionedRevoke,
				revokeWithoutScope));

		assertThat(state.grantedScopes()).containsExactly("account-access");
	}

	@Test
	void unrelatedEventTypesDoNotChangeConsent() {
		ConsentState state = ConsentState.from(List.of(
				grant(1, "call-recording"),
				event(EventType.DISCLOSURE_PROVIDED, 2, profile(Map.of("scope", List.of("balance-inquiry")))),
				event(EventType.CUSTOMER_MESSAGE, 3, profile(Map.of("text", "I agree to a balance inquiry."))),
				event(EventType.TOOL_EXECUTED, 4, profile(Map.of("scope", List.of("account-access")))),
				event(EventType.AGENT_RESPONSE, 5, Map.of())));

		assertThat(state.grantedScopes()).containsExactly("call-recording");
	}

	@Test
	void emptyTimelineProducesAnEmptyConsentState() {
		assertThat(ConsentState.from(List.of()).grantedScopes()).isEmpty();
	}

	private static CallEvent grant(long sequenceNumber, String... scopes) {
		return consent(EventType.CONSENT_GRANTED, sequenceNumber, profile(Map.of("scope", List.of(scopes))));
	}

	private static CallEvent revoke(long sequenceNumber, String... scopes) {
		return consent(EventType.CONSENT_REVOKED, sequenceNumber, profile(Map.of("scope", List.of(scopes))));
	}

	private static CallEvent consent(EventType eventType, long sequenceNumber, Map<String, Object> payload) {
		return event(eventType, sequenceNumber, payload);
	}

	private static Map<String, Object> profile(Map<String, Object> fields) {
		java.util.LinkedHashMap<String, Object> payload = new java.util.LinkedHashMap<>();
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
