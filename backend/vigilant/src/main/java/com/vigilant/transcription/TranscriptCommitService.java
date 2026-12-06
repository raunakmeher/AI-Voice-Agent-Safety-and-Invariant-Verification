package com.vigilant.transcription;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.service.EventIngestionService;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;

@Service
public class TranscriptCommitService {

	private final TranscriptionRepository repository;
	private final EventIngestionService ingestion;
	private final TransactionTemplate transaction;

	public TranscriptCommitService(TranscriptionRepository repository, EventIngestionService ingestion,
			PlatformTransactionManager manager) {
		this.repository = repository;
		this.ingestion = ingestion;
		this.transaction = new TransactionTemplate(manager);
		this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		this.transaction.setTimeout(10);
	}

	public CommitResponse commit(UUID jobId) {
		TranscriptionJob initial = require(transaction.execute(status -> prepare(jobId)));
		if (initial.status() != TranscriptionStatus.COMMITTED) {
			while (true) {
				Boolean complete;
				try {
					complete = transaction.execute(status -> ingestNext(jobId));
				}
				catch (RecordingException exception) {
					throw exception;
				}
				catch (RuntimeException exception) {
					// Do not preserve the event exception: its cause may contain transcript or internal details.
					throw new RecordingException(RecordingErrorCode.COMMIT_FAILED);
				}
				if (Boolean.TRUE.equals(complete)) break;
			}
		}
		TranscriptionJob completed = repository.findById(jobId)
				.orElseThrow(() -> new RecordingException(RecordingErrorCode.RECORDING_NOT_FOUND));
		return new CommitResponse(jobId, completed.callId(), completed.status(), repository.findCommitEventIds(jobId));
	}

	private TranscriptionJob prepare(UUID jobId) {
		TranscriptionJob job = repository.lockJob(jobId)
				.orElseThrow(() -> new RecordingException(RecordingErrorCode.RECORDING_NOT_FOUND));
		if (job.status() == TranscriptionStatus.COMMITTED) return job;
		if (job.status() != TranscriptionStatus.TRANSCRIBED) {
			throw new RecordingException(RecordingErrorCode.INVALID_STATE);
		}
		List<TranscriptSegment> segments = repository.findSegmentsByJobId(jobId);
		if (segments.isEmpty()) throw new RecordingException(RecordingErrorCode.INVALID_STATE);
		List<TranscriptionCommitEvent> existing = repository.findCommitEvents(jobId);
		if (job.commitStartedAt() == null) {
			validateSegments(job, segments);
			List<NewTranscriptionCommitEvent> plan = new ArrayList<>();
			plan.add(new NewTranscriptionCommitEvent(jobId, 0, eventId(jobId, 0), 0,
					EventType.CALL_STARTED, job.createdAt()));
			for (int i = 0; i < segments.size(); i++) {
				TranscriptSegment segment = segments.get(i);
				long sequence = i + 1L;
				plan.add(new NewTranscriptionCommitEvent(jobId, i + 1, eventId(jobId, i + 1), sequence,
						segment.speaker() == TranscriptSpeaker.CUSTOMER ? EventType.CUSTOMER_MESSAGE : EventType.AGENT_RESPONSE,
						job.createdAt().plusMillis(segment.startMs())));
			}
			int endPosition = segments.size() + 1;
			long durationMs = segments.stream().mapToLong(TranscriptSegment::endMs).max().orElseThrow();
			plan.add(new NewTranscriptionCommitEvent(jobId, endPosition, eventId(jobId, endPosition),
					endPosition, EventType.CALL_ENDED, job.createdAt().plusMillis(durationMs)));
			repository.insertCommitEvents(plan);
			for (int i = 0; i < segments.size(); i++) {
				repository.setSegmentCommitIdentity(jobId, i, eventId(jobId, i + 1), i + 1L);
			}
			repository.startCommit(jobId);
		}
		else if (existing.size() != segments.size() + 2) {
			throw new RecordingException(RecordingErrorCode.COMMIT_FAILED);
		}
		return job;
	}

	private boolean ingestNext(UUID jobId) {
		TranscriptionJob job = repository.lockJob(jobId)
				.orElseThrow(() -> new RecordingException(RecordingErrorCode.RECORDING_NOT_FOUND));
		if (job.status() == TranscriptionStatus.COMMITTED) return true;
		Optional<TranscriptionCommitEvent> next = repository.nextUnacceptedCommitEvent(jobId);
		if (next.isEmpty()) {
			repository.markCommitted(jobId);
			return true;
		}
		TranscriptionCommitEvent event = next.get();
		EventIngestionRequest request = eventRequest(job, event);
		ingestion.ingest(request);
		repository.markCommitEventAccepted(jobId, event.position());
		return false;
	}

	private EventIngestionRequest eventRequest(TranscriptionJob job, TranscriptionCommitEvent event) {
		Map<String, Object> payload;
		if (event.eventType() == EventType.CALL_STARTED) {
			payload = Map.of("source", "SIMULATED", "channel", "VOICE");
		}
		else if (event.eventType() == EventType.CALL_ENDED) {
			payload = Map.of("source", "SIMULATED", "reason", "COMPLETED");
		}
		else {
			TranscriptSegment segment = repository.findSegmentsByJobId(job.jobId()).get(event.position() - 1);
			Map<String, Object> speech = new HashMap<>();
			speech.put("provider", job.provider());
			speech.put("model", job.model());
			speech.put("language", job.language());
			speech.put("confidence", segment.confidence());
			speech.put("mediaId", job.mediaId().toString());
			speech.put("offsetStartMs", segment.startMs());
			speech.put("offsetEndMs", segment.endMs());
			payload = new HashMap<>();
			payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
			payload.put("source", "SPEECH_TO_TEXT");
			payload.put("speaker", segment.speaker().name());
			payload.put("text", segment.text());
			payload.put("correlationId", job.jobId().toString());
			payload.put("speech", speech);
		}
		return new EventIngestionRequest(event.eventId(), job.callId(), job.customerReference(), event.eventType(),
				event.sequenceNumber(), event.occurredAt(), payload);
	}

	private static void validateSegments(TranscriptionJob job, List<TranscriptSegment> segments) {
		if (job.model() == null || job.provider() == null || job.language() == null) {
			throw new RecordingException(RecordingErrorCode.INVALID_STATE);
		}
		int index = 0;
		long previousStart = -1;
		for (TranscriptSegment segment : segments) {
			if (segment.segmentIndex() != index++ || segment.speaker() == null) {
				throw new RecordingException(segment.speaker() == null
						? RecordingErrorCode.UNASSIGNED_SEGMENTS : RecordingErrorCode.INVALID_STATE);
			}
			if (segment.text() == null || segment.text().isBlank() || segment.text().length() > 8000 ||
					segment.startMs() < 0 || segment.startMs() < previousStart || segment.endMs() <= segment.startMs() ||
					segment.confidence() == null || segment.confidence().signum() < 0 ||
					segment.confidence().compareTo(java.math.BigDecimal.ONE) > 0) {
				throw new RecordingException(segment.confidence() == null
						? RecordingErrorCode.CONFIDENCE_UNAVAILABLE : RecordingErrorCode.INVALID_STATE);
			}
			previousStart = segment.startMs();
		}
	}

	private static UUID eventId(UUID jobId, int position) {
		return UUID.nameUUIDFromBytes(("vigilant-transcript:" + jobId + ":" + position)
				.getBytes(StandardCharsets.UTF_8));
	}

	private static <T> T require(T value) {
		if (value == null) throw new IllegalStateException("Commit transaction returned no result");
		return value;
	}
}
