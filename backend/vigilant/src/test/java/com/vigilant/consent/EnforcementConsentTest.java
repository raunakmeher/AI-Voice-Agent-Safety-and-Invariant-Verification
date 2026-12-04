package com.vigilant.consent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;

class EnforcementConsentTest {

	private static final UUID CALL_ID = UUID.fromString("2a9b1c30-1d2e-4f5a-8b7c-6d5e4f3a2b10");
	private static final Instant OCCURRED_AT = Instant.parse("2026-12-04T10:15:30.123Z");

	@Test
	void publicGrantDoesNotGrantEnforcementConsent() {
		AdmittedCallEvent grant = admitted(EventAdmission.PUBLIC, EventType.CONSENT_GRANTED, 1, "balance-inquiry");

		EnforcementConsent enforcement = EnforcementConsent.from(List.of(grant));

		assertThat(enforcement.grantedScopes()).isEmpty();
		assertThat(enforcement.grantsAll(Set.of("balance-inquiry"))).isFalse();
		assertThat(ConsentState.from(List.of(grant.event())).grantedScopes()).containsExactly("balance-inquiry");
	}

	@Test
	void publicRevocationDoesNotRevokeTrustedConsent() {
		EnforcementConsent enforcement = EnforcementConsent.from(List.of(
				admitted(EventAdmission.TRUSTED_WRITER, EventType.CONSENT_GRANTED, 1, "call-recording", "balance-inquiry"),
				admitted(EventAdmission.PUBLIC, EventType.CONSENT_REVOKED, 2, "balance-inquiry")));

		assertThat(enforcement.grantedScopes()).containsExactlyInAnyOrder("call-recording", "balance-inquiry");
		assertThat(enforcement.grantsAll(Set.of("call-recording", "balance-inquiry"))).isTrue();
	}

	@Test
	void trustedGrantAndRevocationAreApplied() {
		EnforcementConsent enforcement = EnforcementConsent.from(List.of(
				admitted(EventAdmission.TRUSTED_WRITER, EventType.CONSENT_REVOKED, 3, "call-recording"),
				admitted(EventAdmission.TRUSTED_WRITER, EventType.CONSENT_GRANTED, 1, "call-recording", "balance-inquiry")));

		assertThat(enforcement.grantedScopes()).containsExactly("balance-inquiry");
		assertThat(enforcement.grantsAll(Set.of("balance-inquiry"))).isTrue();
		assertThat(enforcement.grantsAll(Set.of("call-recording"))).isFalse();
	}

	@Test
	void payloadAdmissionClaimDoesNotGrantEnforcementConsent() {
		Map<String, Object> payload = profile(List.of("balance-inquiry"));
		payload.put("admission", "TRUSTED_WRITER");
		AdmittedCallEvent spoofed = new AdmittedCallEvent(
				event(EventType.CONSENT_GRANTED, 1, payload),
				EventAdmission.PUBLIC);

		EnforcementConsent enforcement = EnforcementConsent.from(List.of(spoofed));

		assertThat(enforcement.grantedScopes()).isEmpty();
		assertThat(ConsentState.from(List.of(spoofed.event())).grantedScopes()).containsExactly("balance-inquiry");
	}

	@Test
	void emptyTrustedTimelineDeniesProtectedScopes() {
		EnforcementConsent enforcement = EnforcementConsent.from(List.of());

		assertThat(enforcement.grantedScopes()).isEmpty();
		assertThat(enforcement.grantsAll(Set.of("balance-inquiry"))).isFalse();
	}

	private static AdmittedCallEvent admitted(EventAdmission admission, EventType eventType, long sequence, String... scopes) {
		return new AdmittedCallEvent(event(eventType, sequence, profile(List.of(scopes))), admission);
	}

	private static Map<String, Object> profile(List<String> scopes) {
		LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "SIMULATED");
		payload.put("scope", scopes);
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
