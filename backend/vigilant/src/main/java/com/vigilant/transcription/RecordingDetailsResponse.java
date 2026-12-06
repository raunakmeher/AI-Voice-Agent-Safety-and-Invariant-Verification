package com.vigilant.transcription;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record RecordingDetailsResponse(
		UUID jobId,
		UUID callId,
		UUID mediaId,
		TranscriptionStatus status,
		String failureCode,
		String model,
		String provider,
		String language,
		BigDecimal languageProbability,
		List<Segment> segments) {

	public record Segment(UUID segmentId, int index, long startMs, long endMs, String text,
			BigDecimal confidence, TranscriptSpeaker speaker) {
	}

	public static RecordingDetailsResponse from(TranscriptionJob job, List<TranscriptSegment> segments) {
		return new RecordingDetailsResponse(job.jobId(), job.callId(), job.mediaId(), job.status(), job.failureCode(),
				job.model(), job.provider(), job.language(), job.languageProbability(), segments.stream()
						.map(segment -> new Segment(segment.segmentId(), segment.segmentIndex(), segment.startMs(),
								segment.endMs(), segment.text(), segment.confidence(), segment.speaker()))
						.toList());
	}
}
