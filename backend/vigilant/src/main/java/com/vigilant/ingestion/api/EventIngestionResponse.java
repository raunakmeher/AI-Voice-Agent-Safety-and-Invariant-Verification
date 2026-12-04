package com.vigilant.ingestion.api;

import java.util.UUID;

import com.vigilant.ingestion.domain.IngestionStatus;

public record EventIngestionResponse(
		UUID eventId,
		IngestionStatus status,
		String message
) {
}
