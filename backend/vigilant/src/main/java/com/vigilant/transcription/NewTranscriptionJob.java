package com.vigilant.transcription;

import java.util.UUID;

public record NewTranscriptionJob(
		UUID jobId,
		UUID callId,
		String customerReference,
		UUID mediaId,
		String contentSha256,
		long byteSize,
		String mediaType,
		String model,
		String language) {
}
