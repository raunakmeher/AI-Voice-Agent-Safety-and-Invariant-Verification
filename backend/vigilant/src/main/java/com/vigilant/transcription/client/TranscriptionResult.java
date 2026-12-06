package com.vigilant.transcription.client;

import java.util.List;

public record TranscriptionResult(
		String model,
		String provider,
		String language,
		Double languageProbability,
		List<TranscriptionSegment> segments) {
}
