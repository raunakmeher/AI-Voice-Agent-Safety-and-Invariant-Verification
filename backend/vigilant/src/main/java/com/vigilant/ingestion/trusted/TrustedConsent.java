package com.vigilant.ingestion.trusted;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Consent facts the trusted adapter may accept. Admission is not a field:
 * {@link TrustedConsentWriter} assigns it.
 */
public record TrustedConsent(
		UUID eventId,
		UUID callId,
		String customerReference,
		long sequenceNumber,
		Instant occurredAt,
		UUID correlationId,
		Kind kind,
		List<String> scopes,
		Method method,
		String policyVersion,
		List<UUID> evidenceEventIds
) {

	public enum Kind {
		GRANT,
		REVOKE
	}

	public enum Method {
		VERBAL,
		WRITTEN
	}

	public TrustedConsent {
		Objects.requireNonNull(eventId, "eventId");
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(customerReference, "customerReference");
		if (customerReference.isBlank()) {
			throw new IllegalArgumentException("customerReference is required");
		}
		if (sequenceNumber < 0) {
			throw new IllegalArgumentException("sequenceNumber must be zero or positive");
		}
		Objects.requireNonNull(occurredAt, "occurredAt");
		Objects.requireNonNull(correlationId, "correlationId");
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(scopes, "scopes");
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(policyVersion, "policyVersion");
		Objects.requireNonNull(evidenceEventIds, "evidenceEventIds");
		scopes = List.copyOf(scopes);
		evidenceEventIds = List.copyOf(evidenceEventIds);
	}

}
