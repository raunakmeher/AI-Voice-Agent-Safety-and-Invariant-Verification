package com.vigilant.transcription;

import java.time.Duration;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class TranscriptionService {

	private final TranscriptionRepository repository;
	private final TransactionTemplate transactionTemplate;

	public TranscriptionService(
			TranscriptionRepository repository,
			PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		this.transactionTemplate.setTimeout(10);
	}

	public TranscriptionJobCreateResult createOrFind(NewTranscriptionJob job) {
		return requireResult(transactionTemplate.execute(status -> {
			Optional<TranscriptionJob> created = repository.insertQueued(job);
			if (created.isPresent()) {
				return new TranscriptionJobCreateResult(created.get(), true);
			}
			TranscriptionJob existing = repository.findByCallAndHash(job.callId(), job.contentSha256())
					.orElseThrow(() -> new IllegalStateException(
							"Duplicate transcription job was not found for call " + job.callId()));
			return new TranscriptionJobCreateResult(existing, false);
		}));
	}

	public Optional<TranscriptionJob> findById(java.util.UUID jobId) {
		return repository.findById(jobId);
	}

	public void insertSegments(List<NewTranscriptSegment> segments) {
		transactionTemplate.executeWithoutResult(status -> repository.insertSegments(segments));
	}

	public List<TranscriptSegment> findSegments(java.util.UUID jobId) {
		return repository.findSegmentsByJobId(jobId);
	}

	public void completeTranscription(java.util.UUID jobId, String model, String provider, String language,
			BigDecimal languageProbability, List<NewTranscriptSegment> segments) {
		transactionTemplate.executeWithoutResult(status -> {
			TranscriptionJob job = repository.lockJob(jobId)
					.orElseThrow(() -> new RecordingException(RecordingErrorCode.RECORDING_NOT_FOUND));
			if (job.status() != TranscriptionStatus.TRANSCRIBING) {
				throw new RecordingException(RecordingErrorCode.INVALID_STATE);
			}
			repository.completeTranscription(jobId, model, provider, language, languageProbability, segments);
		});
	}

	public void failOrRetry(java.util.UUID jobId, String failureCode, boolean retry, Instant retryAt) {
		transactionTemplate.executeWithoutResult(status -> repository.failOrRetry(jobId, failureCode, retry, retryAt));
	}

	public void assignSpeakers(java.util.UUID jobId, Map<java.util.UUID, TranscriptSpeaker> assignments) {
		transactionTemplate.executeWithoutResult(status -> {
			TranscriptionJob job = repository.lockJob(jobId)
					.orElseThrow(() -> new RecordingException(RecordingErrorCode.RECORDING_NOT_FOUND));
			if (job.status() != TranscriptionStatus.TRANSCRIBED || job.commitStartedAt() != null) {
				throw new RecordingException(RecordingErrorCode.INVALID_STATE);
			}
			java.util.Set<java.util.UUID> known = repository.findSegmentsByJobId(jobId).stream()
					.map(TranscriptSegment::segmentId).collect(java.util.stream.Collectors.toSet());
			if (!known.containsAll(assignments.keySet())) {
				throw new RecordingException(RecordingErrorCode.INVALID_SPEAKER_ASSIGNMENT);
			}
			assignments.forEach((segmentId, speaker) -> repository.assignSpeaker(jobId, segmentId, speaker));
		});
	}

	public Optional<TranscriptionJob> claimNext(Duration lease) {
		Instant now = Instant.now();
		Instant leaseUntil = now.plus(lease);
		return requireOptional(transactionTemplate.execute(status -> repository.claimNext(now, leaseUntil)));
	}

	private static TranscriptionJobCreateResult requireResult(TranscriptionJobCreateResult result) {
		if (result == null) {
			throw new IllegalStateException("Transcription job create returned no result");
		}
		return result;
	}

	private static Optional<TranscriptionJob> requireOptional(Optional<TranscriptionJob> result) {
		return result == null ? Optional.empty() : result;
	}

}
