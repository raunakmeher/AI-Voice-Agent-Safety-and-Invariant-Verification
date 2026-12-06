package com.vigilant.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.service.EventIngestionService;
import com.vigilant.support.PostgresIntegrationSupport;

class TranscriptCommitIntegrationTest extends PostgresIntegrationSupport {

	@Autowired private TranscriptionService transcriptions;
	@Autowired private TranscriptionRepository repository;
	@Autowired private TranscriptCommitService commits;
	@Autowired private JdbcClient jdbc;
	@MockitoSpyBean private EventIngestionService ingestion;

	@Test
	void commitsOrderedEventsAndReplaysWithSameIds() {
		UUID jobId = transcribedJob(List.of(
				new NewTranscriptSegment(UUID.randomUUID(), null, 0, 0, 400, "hello", new BigDecimal("0.82"), null, null, null),
				new NewTranscriptSegment(UUID.randomUUID(), null, 1, 500, 900, "welcome", new BigDecimal("0.91"), null, null, null)));
		List<TranscriptSegment> segments = transcriptions.findSegments(jobId);
		transcriptions.assignSpeakers(jobId, Map.of(segments.get(0).segmentId(), TranscriptSpeaker.CUSTOMER,
				segments.get(1).segmentId(), TranscriptSpeaker.AGENT));

		CommitResponse first = commits.commit(jobId);
		CommitResponse replay = commits.commit(jobId);

		assertThat(first.status()).isEqualTo(TranscriptionStatus.COMMITTED);
		assertThat(first.eventIds()).hasSize(4).containsExactlyElementsOf(replay.eventIds());
		List<Map<String, Object>> events = jdbc.sql("""
				SELECT event_type, sequence_number, occurred_at, CAST(payload AS text) AS payload
				FROM call_events WHERE call_id = :callId ORDER BY sequence_number
				""").param("callId", first.callId()).query((rs, row) -> Map.<String, Object>of(
				"type", rs.getString("event_type"), "sequence", rs.getLong("sequence_number"),
				"occurred", rs.getObject("occurred_at"), "payload", rs.getString("payload"))).list();
		assertThat(events).extracting(row -> row.get("type"))
				.containsExactly("CALL_STARTED", "CUSTOMER_MESSAGE", "AGENT_RESPONSE", "CALL_ENDED");
		assertThat(events).extracting(row -> row.get("sequence")).containsExactly(0L, 1L, 2L, 3L);
		assertThat(events.get(1).get("payload").toString()).contains("SPEECH_TO_TEXT", "faster-whisper", "0.820", "offsetStartMs");
		assertThat(events.get(2).get("payload").toString()).contains("welcome", "AGENT");
		assertThat(jdbc.sql("SELECT COUNT(*) FROM transcription_commit_events WHERE job_id = :jobId AND accepted_at IS NOT NULL")
				.param("jobId", jobId).query(Long.class).single()).isEqualTo(4L);
	}

	@Test
	void refusesUnassignedAndMissingConfidenceWithoutInventingValues() {
		UUID unassignedJob = transcribedJob(List.of(new NewTranscriptSegment(
				UUID.randomUUID(), null, 0, 0, 400, "hello", new BigDecimal("0.82"), null, null, null)));
		assertThatThrownBy(() -> commits.commit(unassignedJob))
				.isInstanceOf(RecordingException.class)
				.satisfies(error -> assertThat(((RecordingException) error).code()).isEqualTo(RecordingErrorCode.UNASSIGNED_SEGMENTS));

		UUID missingConfidenceJob = transcribedJob(List.of(new NewTranscriptSegment(
				UUID.randomUUID(), null, 0, 0, 400, "hello", null, null, null, null)));
		TranscriptSegment segment = transcriptions.findSegments(missingConfidenceJob).getFirst();
		transcriptions.assignSpeakers(missingConfidenceJob, Map.of(segment.segmentId(), TranscriptSpeaker.CUSTOMER));
		assertThatThrownBy(() -> commits.commit(missingConfidenceJob))
				.isInstanceOf(RecordingException.class)
				.satisfies(error -> assertThat(((RecordingException) error).code()).isEqualTo(RecordingErrorCode.CONFIDENCE_UNAVAILABLE));
		assertThat(repository.findCommitEvents(missingConfidenceJob)).isEmpty();
	}

	@Test
	void resumesAfterAnEarlierEventWasAcceptedAndNeverEndsTheCallEarly() {
		UUID jobId = transcribedJob(List.of(new NewTranscriptSegment(
				UUID.randomUUID(), null, 0, 0, 400, "hello", new BigDecimal("0.82"), null, null, null)));
		TranscriptSegment segment = transcriptions.findSegments(jobId).getFirst();
		transcriptions.assignSpeakers(jobId, Map.of(segment.segmentId(), TranscriptSpeaker.CUSTOMER));
		UUID callId = transcriptions.findById(jobId).orElseThrow().callId();
		AtomicBoolean failUtteranceOnce = new AtomicBoolean(true);
		doAnswer(invocation -> {
			EventIngestionRequest request = invocation.getArgument(0);
			if (request.eventType() == EventType.CUSTOMER_MESSAGE && failUtteranceOnce.compareAndSet(true, false)) {
				throw new IllegalStateException("private transcript failure at C:\\private\\file.wav");
			}
			return invocation.callRealMethod();
		}).when(ingestion).ingest(any(EventIngestionRequest.class));
		assertThatThrownBy(() -> commits.commit(jobId)).isInstanceOf(RecordingException.class)
				.satisfies(error -> assertThat(((RecordingException) error).code()).isEqualTo(RecordingErrorCode.COMMIT_FAILED));
		assertThat(jdbc.sql("SELECT event_type FROM call_events WHERE call_id = :callId ORDER BY sequence_number")
				.param("callId", callId).query(String.class).list()).containsExactly("CALL_STARTED");
		assertThat(jdbc.sql("SELECT COUNT(*) FROM transcription_commit_events WHERE job_id = :jobId AND accepted_at IS NOT NULL")
				.param("jobId", jobId).query(Long.class).single()).isEqualTo(1L);

		doCallRealMethod().when(ingestion).ingest(any(EventIngestionRequest.class));
		CommitResponse resumed = commits.commit(jobId);
		assertThat(resumed.status()).isEqualTo(TranscriptionStatus.COMMITTED);
		assertThat(jdbc.sql("SELECT event_type FROM call_events WHERE call_id = :callId ORDER BY sequence_number")
				.param("callId", callId).query(String.class).list())
				.containsExactly("CALL_STARTED", "CUSTOMER_MESSAGE", "CALL_ENDED");
	}

	private UUID transcribedJob(List<NewTranscriptSegment> input) {
		UUID jobId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String hash = UUID.randomUUID().toString().replace("-", "").repeat(2);
		transcriptions.createOrFind(new NewTranscriptionJob(jobId, callId, "customer-ref", UUID.randomUUID(),
				hash, 100, "audio/wav", null, null));
		jdbc.sql("UPDATE transcription_jobs SET status = 'TRANSCRIBING' WHERE job_id = :jobId")
				.param("jobId", jobId).update();
		List<NewTranscriptSegment> segments = input.stream().map(segment -> new NewTranscriptSegment(
				segment.segmentId(), jobId, segment.segmentIndex(), segment.startMs(), segment.endMs(), segment.text(),
				segment.confidence(), segment.speaker(), null, null)).toList();
		transcriptions.completeTranscription(jobId, "small", "faster-whisper", "en", new BigDecimal("0.98"), segments);
		return jobId;
	}
}
