package com.vigilant.transcription;

import java.time.Instant;
import java.util.UUID;

import com.vigilant.ingestion.domain.EventType;

public record NewTranscriptionCommitEvent(
		UUID jobId,
		int position,
		UUID eventId,
		long sequenceNumber,
		EventType eventType,
		Instant occurredAt) {
}
