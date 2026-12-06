package com.vigilant.transcription;

import java.math.BigDecimal;
import java.util.UUID;

public record NewTranscriptSegment(
		UUID segmentId,
		UUID jobId,
		int segmentIndex,
		long startMs,
		long endMs,
		String text,
		BigDecimal confidence,
		TranscriptSpeaker speaker,
		UUID eventId,
		Long sequenceNumber) {
}
