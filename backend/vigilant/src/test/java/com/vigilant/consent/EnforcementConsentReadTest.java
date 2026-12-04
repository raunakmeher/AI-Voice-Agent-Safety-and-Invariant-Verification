package com.vigilant.consent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.support.PostgresIntegrationSupport;

class EnforcementConsentReadTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private CallEventRepository callEventRepository;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void enforcementReadsAdmissionFromTheColumn() {
		UUID callId = UUID.randomUUID();
		UUID publicGrant = UUID.randomUUID();
		UUID publicRevoke = UUID.randomUUID();
		post(consentEvent(publicGrant, callId, "CONSENT_GRANTED", 1, "account-access"));
		post(consentEvent(publicRevoke, callId, "CONSENT_REVOKED", 2, "balance-inquiry"));
		UUID trustedGrant = insertTrustedConsent(callId, "CONSENT_GRANTED", 3, "balance-inquiry", "call-recording");

		List<AdmittedCallEvent> timeline = callEventRepository.findAdmittedByCallIdOrderBySequenceNumber(callId);
		EnforcementConsent beforeRevoke = EnforcementConsent.from(timeline);

		assertThat(timeline).extracting(AdmittedCallEvent::admission)
				.containsExactly(EventAdmission.PUBLIC, EventAdmission.PUBLIC, EventAdmission.TRUSTED_WRITER);
		assertThat(timeline.get(2).event().payload()).doesNotContainKey("admission");
		assertThat(ConsentState.from(timeline.stream().map(AdmittedCallEvent::event).toList()).grantedScopes())
				.contains("account-access");
		assertThat(beforeRevoke.grantedScopes()).containsExactlyInAnyOrder("balance-inquiry", "call-recording");
		assertThat(beforeRevoke.grantsAll(java.util.Set.of("balance-inquiry"))).isTrue();

		UUID trustedRevoke = insertTrustedConsent(callId, "CONSENT_REVOKED", 4, "call-recording");
		EnforcementConsent afterRevoke = EnforcementConsent.from(
				callEventRepository.findAdmittedByCallIdOrderBySequenceNumber(callId));

		assertThat(afterRevoke.grantedScopes()).containsExactly("balance-inquiry");
		assertThat(afterRevoke.grantsAll(java.util.Set.of("call-recording"))).isFalse();
		assertThat(admission(publicGrant)).isEqualTo("PUBLIC");
		assertThat(admission(publicRevoke)).isEqualTo("PUBLIC");
		assertThat(admission(trustedGrant)).isEqualTo("TRUSTED_WRITER");
		assertThat(admission(trustedRevoke)).isEqualTo("TRUSTED_WRITER");
	}

	private UUID insertTrustedConsent(UUID callId, String eventType, long sequenceNumber, String... scopes) {
		UUID eventId = UUID.randomUUID();
		String scopeJson = java.util.Arrays.stream(scopes)
				.map(scope -> "\"" + scope + "\"")
				.reduce((left, right) -> left + "," + right)
				.orElse("");
		String payload = """
				{
				  "schemaVersion": "vigilant.transcript.v1",
				  "source": "SIMULATED",
				  "scope": [%s]
				}
				""".formatted(scopeJson);
		jdbcClient.sql("""
				INSERT INTO call_events (
				    event_id, call_id, customer_reference, event_type, sequence_number, occurred_at, payload, admission
				) VALUES (
				    :eventId, :callId, 'cust-100', :eventType, :sequenceNumber, :occurredAt,
				    CAST(:payload AS jsonb), 'TRUSTED_WRITER'
				)
				""")
				.param("eventId", eventId)
				.param("callId", callId)
				.param("eventType", eventType)
				.param("sequenceNumber", sequenceNumber)
				.param("occurredAt", OffsetDateTime.ofInstant(Instant.parse(OCCURRED_AT), ZoneOffset.UTC))
				.param("payload", payload)
				.update();
		return eventId;
	}

	private void post(String json) {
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

	private String admission(UUID eventId) {
		return jdbcClient.sql("SELECT admission FROM call_events WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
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
