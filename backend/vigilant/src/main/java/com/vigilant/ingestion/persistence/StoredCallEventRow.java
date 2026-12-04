package com.vigilant.ingestion.persistence;

import java.time.Instant;
import java.util.UUID;

import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;

public record StoredCallEventRow(
		UUID eventId,
		UUID callId,
		EventType eventType,
		long sequenceNumber,
		Instant occurredAt,
		String payloadJson,
		Instant receivedAt,
		EventAdmission admission
) {
}
