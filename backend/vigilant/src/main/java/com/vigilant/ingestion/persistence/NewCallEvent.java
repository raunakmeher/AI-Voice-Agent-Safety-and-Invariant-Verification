package com.vigilant.ingestion.persistence;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.EventType;

import tools.jackson.databind.json.JsonMapper;

public record NewCallEvent(
		UUID eventId,
		UUID callId,
		String customerReference,
		EventType eventType,
		long sequenceNumber,
		Instant occurredAt,
		String payloadJson
) {

	public static NewCallEvent from(EventIngestionRequest request, JsonMapper jsonMapper) {
		return new NewCallEvent(
				request.eventId(),
				request.callId(),
				request.customerReference(),
				request.eventType(),
				request.sequenceNumber(),
				request.occurredAt().truncatedTo(ChronoUnit.MICROS),
				jsonMapper.writeValueAsString(request.payload()));
	}

}
