package com.vigilant.transcription;

import java.time.Instant;
import java.util.UUID;

public record TranscriptionJob(
		UUID jobId,
		UUID callId,
		String customerReference,
		UUID mediaId,
		String contentSha256,
		long byteSize,
		String mediaType,
		TranscriptionStatus status,
		String failureCode,
		String model,
	String provider,
		String language,
	java.math.BigDecimal languageProbability,
	int attemptCount,
	Instant commitStartedAt,
		Instant createdAt,
		Instant updatedAt,
		Instant claimedAt,
		Instant leaseUntil) {
}
