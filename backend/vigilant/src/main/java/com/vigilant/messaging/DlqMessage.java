package com.vigilant.messaging;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

public record DlqMessage(
		UUID eventId,
		UUID callId,
		String eventType,
		String failureCategory,
		int attemptCount,
		Instant failedAt,
		JsonNode envelope
) {
}
