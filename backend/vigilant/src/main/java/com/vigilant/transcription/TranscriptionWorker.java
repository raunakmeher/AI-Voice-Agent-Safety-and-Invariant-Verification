package com.vigilant.transcription;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.vigilant.transcription.client.TranscriptionClient;
import com.vigilant.transcription.client.TranscriptionClientException;
import com.vigilant.transcription.client.TranscriptionErrorCode;
import com.vigilant.transcription.client.TranscriptionResult;
import com.vigilant.transcription.client.TranscriptionSegment;

@Component
@ConditionalOnProperty(name = "vigilant.transcription.worker-enabled", havingValue = "true", matchIfMissing = true)
public class TranscriptionWorker {

	private final TranscriptionService service;
	private final PrivateAudioStorage storage;
	private final TranscriptionClient client;
	private final RecordingProperties properties;

	public TranscriptionWorker(TranscriptionService service, PrivateAudioStorage storage,
			TranscriptionClient client, RecordingProperties properties) {
		this.service = service;
		this.storage = storage;
		this.client = client;
		this.properties = properties;
	}

	@Scheduled(fixedDelayString = "${vigilant.transcription.poll-interval-ms:1000}")
	public void poll() {
		processOne();
	}

	public boolean processOne() {
		TranscriptionJob job = service.claimNext(properties.getClaimLease()).orElse(null);
		if (job == null) return false;
		if (job.attemptCount() > properties.getMaxAttempts()) {
			fail(job, TranscriptionErrorCode.TRANSCRIPTION_FAILED, false);
			storage.delete(job.mediaId());
			return true;
		}
		Path audio = storage.resolve(job.mediaId());
		if (!Files.isRegularFile(audio)) {
			fail(job, TranscriptionErrorCode.DECODE_FAILED, false);
			storage.delete(job.mediaId());
			return true;
		}
		try {
			if (Files.size(audio) > properties.getMaxUploadSize().toBytes()) throw new IOException();
			byte[] bytes = Files.readAllBytes(audio);
			TranscriptionResult result = client.transcribe(bytes, MediaType.parseMediaType(job.mediaType()));
			List<NewTranscriptSegment> segments = validatedSegments(job, result);
			service.completeTranscription(job.jobId(), result.model(), result.provider(), result.language(),
					result.languageProbability() == null ? null : BigDecimal.valueOf(result.languageProbability()), segments);
			storage.delete(job.mediaId());
		}
		catch (TranscriptionClientException exception) {
			TranscriptionErrorCode code = exception.getErrorCode();
			boolean transientFailure = code == TranscriptionErrorCode.ENGINE_UNAVAILABLE ||
					code == TranscriptionErrorCode.TRANSCRIPTION_TIMEOUT;
			fail(job, code, transientFailure);
			if (!transientFailure || job.attemptCount() >= properties.getMaxAttempts()) storage.delete(job.mediaId());
		}
		catch (Exception exception) {
			fail(job, TranscriptionErrorCode.TRANSCRIPTION_FAILED, false);
			storage.delete(job.mediaId());
		}
		return true;
	}

	private void fail(TranscriptionJob job, TranscriptionErrorCode code, boolean transientFailure) {
		boolean retry = transientFailure && job.attemptCount() < properties.getMaxAttempts();
		Instant retryAt = retry ? Instant.now().plusMillis(properties.getRetryDelayMs()) : Instant.now();
		try {
			service.failOrRetry(job.jobId(), code.name(), retry, retryAt);
		}
		catch (RuntimeException ignored) {
			// Leave the lease to expire; the next worker claim will recover the job without logging internals.
		}
	}

	private static List<NewTranscriptSegment> validatedSegments(TranscriptionJob job, TranscriptionResult result) {
		if (result == null || result.segments() == null || result.segments().isEmpty() ||
				blank(result.model()) || result.model().length() > 100 || blank(result.provider()) ||
				result.provider().length() > 100 || result.language() == null ||
				!result.language().matches("[a-zA-Z]{2,3}(-[A-Za-z0-9]{2,8})*") ||
				(result.languageProbability() != null && !probability(result.languageProbability()))) {
			throw new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
		List<NewTranscriptSegment> segments = new ArrayList<>();
		long previousStart = -1;
		for (int i = 0; i < result.segments().size(); i++) {
			TranscriptionSegment segment = result.segments().get(i);
			if (segment == null || segment.index() != i || segment.startMs() < 0 ||
					segment.endMs() <= segment.startMs() || segment.startMs() < previousStart ||
					segment.text() == null || segment.text().isBlank() || segment.text().length() > 8000 ||
					(segment.confidence() != null && !probability(segment.confidence()))) {
				throw new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_FAILED);
			}
			previousStart = segment.startMs();
			segments.add(new NewTranscriptSegment(java.util.UUID.randomUUID(), job.jobId(), i,
					segment.startMs(), segment.endMs(), segment.text(),
					segment.confidence() == null ? null : BigDecimal.valueOf(segment.confidence()), null, null, null));
		}
		return List.copyOf(segments);
	}

	private static boolean blank(String text) {
		return text == null || text.isBlank();
	}

	private static boolean probability(double value) {
		return Double.isFinite(value) && value >= 0 && value <= 1;
	}
}
