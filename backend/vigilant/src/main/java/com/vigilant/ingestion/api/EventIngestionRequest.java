package com.vigilant.ingestion.api;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.vigilant.ingestion.domain.EventType;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record EventIngestionRequest(
		@NotNull UUID eventId,
		@NotNull UUID callId,
		@NotBlank @Size(max = 100) String customerReference,
		@NotNull EventType eventType,
		@NotNull @PositiveOrZero Long sequenceNumber,
		@NotNull Instant occurredAt,
		@NotNull Map<String, Object> payload
) {
}
