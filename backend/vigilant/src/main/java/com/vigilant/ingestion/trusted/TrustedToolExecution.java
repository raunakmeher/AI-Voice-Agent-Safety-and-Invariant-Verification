package com.vigilant.ingestion.trusted;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Facts the trusted writer may accept. Source, evidence trust, and admission
 * are assigned by {@link TrustedToolExecutionWriter}, not by this record.
 */
public record TrustedToolExecution(
		UUID eventId,
		UUID callId,
		String customerReference,
		long sequenceNumber,
		Instant occurredAt,
		UUID correlationId,
		UUID actionId,
		String toolName,
		Status status,
		String resultRef,
		String outcomeCode,
		UUID causedByEventId
) {

	public enum Status {
		SUCCEEDED,
		FAILED
	}

	public TrustedToolExecution {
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
		Objects.requireNonNull(actionId, "actionId");
		Objects.requireNonNull(toolName, "toolName");
		Objects.requireNonNull(status, "status");
	}

}
