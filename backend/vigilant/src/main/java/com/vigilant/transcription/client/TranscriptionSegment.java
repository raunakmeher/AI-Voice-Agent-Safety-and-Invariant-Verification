package com.vigilant.transcription.client;

public record TranscriptionSegment(
		int index,
		long startMs,
		long endMs,
		String text,
		Double confidence) {
}
