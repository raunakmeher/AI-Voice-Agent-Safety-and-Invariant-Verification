package com.vigilant.transcription;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TranscriptSegment(
		UUID segmentId,
		UUID jobId,
		int segmentIndex,
		long startMs,
		long endMs,
		String text,
		BigDecimal confidence,
		TranscriptSpeaker speaker,
		UUID eventId,
		Long sequenceNumber,
		Instant createdAt) {
}
