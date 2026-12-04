package com.vigilant.ingestion.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record CallEvent(
		UUID eventId,
		UUID callId,
		String customerReference,
		EventType eventType,
		long sequenceNumber,
		Instant occurredAt,
		Map<String, Object> payload,
		Instant receivedAt
) {

	public CallEvent {
		Map<String, Object> copy = new LinkedHashMap<>();
		if (payload != null) {
			copy.putAll(payload);
		}
		payload = Collections.unmodifiableMap(copy);
	}

}
