package com.vigilant.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.outbox.OutboxRepository;
import com.vigilant.ingestion.outbox.OutboxRepository.ClaimedOutbox;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.ingestion.persistence.IngestionDecision;
import com.vigilant.ingestion.persistence.NewCallEvent;
import com.vigilant.ingestion.trusted.TrustedConsent;
import com.vigilant.ingestion.trusted.TrustedConsent.Kind;
import com.vigilant.ingestion.trusted.TrustedConsent.Method;
import com.vigilant.ingestion.trusted.TrustedConsentWriter;
import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EventOutboxIntegrationTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private CallEventRepository callEventRepository;

	@Autowired
	private OutboxRepository outboxRepository;

	@Autowired
	private OutboxProperties outboxProperties;

	@Autowired
	private MessagingMetrics metrics;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private TransactionTemplate transactionTemplate;

	@Autowired
	private TrustedConsentWriter trustedConsentWriter;

	@Autowired
	private EventProcessingService eventProcessingService;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
		transactionTemplate = new TransactionTemplate(transactionManager);
		eventProcessingService.clearFault();
	}

	@Test
	void newEventCreatesOneOutboxRecord() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();

		ResponseEntity<String> response = post(event(eventId, callId, "CALL_STARTED", 1, "{}"));

		assertThat(response.getStatusCode().value()).isEqualTo(202);
		assertThat(countOutbox(eventId)).isEqualTo(1);
		JsonNode envelope = envelope(eventId);
		assertThat(envelope.path("eventId").asString()).isEqualTo(eventId.toString());
		assertThat(envelope.path("callId").asString()).isEqualTo(callId.toString());
		assertThat(envelope.path("sequenceNumber").asLong()).isEqualTo(1);
		assertThat(envelope.path("eventType").asString()).isEqualTo("CALL_STARTED");
		assertThat(envelope.path("admission").asString()).isEqualTo("PUBLIC");
		assertThat(envelope.path("envelopeVersion").asInt()).isEqualTo(1);
		assertThat(status(eventId)).isEqualTo("PENDING");
	}

	@Test
	void duplicateEventDoesNotCreateAnotherOutboxRecord() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String body = event(eventId, callId, "CUSTOMER_MESSAGE", 4, "{\"text\":\"hello\"}");

		assertThat(post(body).getStatusCode().value()).isEqualTo(202);
		assertThat(post(body).getStatusCode().value()).isEqualTo(200);
		assertThat(countOutbox(eventId)).isEqualTo(1);
	}

	@Test
	void conflictingEventDoesNotCreateAnOutboxRecord() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		assertThat(post(event(eventId, callId, "CALL_STARTED", 1, "{}")).getStatusCode().value()).isEqualTo(202);

		ResponseEntity<String> conflict = post(event(eventId, callId, "CALL_ENDED", 1, "{}"));
		UUID rejected = UUID.randomUUID();
		ResponseEntity<String> sequenceConflict = post(event(rejected, callId, "CALL_ENDED", 1, "{}"));

		assertThat(conflict.getStatusCode().value()).isEqualTo(409);
		assertThat(sequenceConflict.getStatusCode().value()).isEqualTo(409);
		assertThat(countOutbox(eventId)).isEqualTo(1);
		assertThat(countOutbox(rejected)).isZero();
		assertThat(countEvents(rejected)).isZero();
	}

	@Test
	void eventAndOutboxRollBackTogether() {
		NewCallEvent event = new NewCallEvent(
				UUID.randomUUID(),
				UUID.randomUUID(),
				"cust-100",
				EventType.CALL_STARTED,
				1,
				Instant.parse(OCCURRED_AT),
				"{}");

		transactionTemplate.executeWithoutResult(status -> {
			IngestionDecision decision = callEventRepository.insert(event);
			assertThat(decision).isEqualTo(IngestionDecision.ACCEPTED);
			status.setRollbackOnly();
		});

		assertThat(countEvents(event.eventId())).isZero();
		assertThat(countOutbox(event.eventId())).isZero();
	}

	@Test
	void payloadAdmissionClaimStaysPublicWhileTrustedConsentIsMarkedByTheServer() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		post(event(eventId, callId, "CALL_STARTED", 1, "{\"admission\":\"TRUSTED_WRITER\"}"));
		assertThat(envelope(eventId).path("admission").asString()).isEqualTo("PUBLIC");
		assertThat(envelope(eventId).path("payload").path("admission").asString()).isEqualTo("TRUSTED_WRITER");

		UUID consentId = UUID.randomUUID();
		trustedConsentWriter.record(new TrustedConsent(
				consentId,
				callId,
				"cust-100",
				2,
				Instant.parse(OCCURRED_AT),
				UUID.randomUUID(),
				Kind.GRANT,
				List.of("balance-inquiry"),
				Method.VERBAL,
				"2026-01",
				List.of(UUID.randomUUID())));

		assertThat(envelope(consentId).path("admission").asString()).isEqualTo("TRUSTED_WRITER");
		assertThat(envelope(consentId).path("payload").path("source").asString()).isEqualTo("SIMULATED");
		assertThat(countOutbox(consentId)).isEqualTo(1);
	}

	@Test
	void executionReturnsBeforeAsynchronousPublication() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		UUID executionId = UUID.randomUUID();
		trustedConsentWriter.record(new TrustedConsent(
				UUID.randomUUID(),
				callId,
				"cust-100",
				1,
				Instant.parse(OCCURRED_AT),
				UUID.randomUUID(),
				Kind.GRANT,
				List.of("balance-inquiry"),
				Method.VERBAL,
				"2026-01",
				List.of(UUID.randomUUID())));

		ResponseEntity<String> response = postExecute("""
				{
				  "executionId": "%s",
				  "callId": "%s",
				  "actionId": "%s",
				  "toolName": "getAvailableBalance",
				  "arguments": {"accountRef": "primary"}
				}
				""".formatted(executionId, callId, actionId));

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
		assertThat(response.getBody()).contains("SUCCEEDED");
		Long pending = jdbcClient.sql("""
				SELECT COUNT(*)
				FROM event_outbox
				WHERE call_id = :callId AND status = 'PENDING'
				""")
				.param("callId", callId)
				.query(Long.class)
				.single();
		assertThat(pending).isGreaterThanOrEqualTo(2);
		Long processed = jdbcClient.sql("""
				SELECT COUNT(*) FROM processed_events WHERE call_id = :callId
				""")
				.param("callId", callId)
				.query(Long.class)
				.single();
		assertThat(processed).isZero();
	}

	@Test
	void failedPublicationStaysRetryableAndAPublishedRowIsNotClaimedAgain() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		post(event(eventId, callId, "CALL_STARTED", 1, "{}"));
		AtomicInteger attempts = new AtomicInteger();
		List<String> keys = new ArrayList<>();
		OutboxPublisher publisher = new OutboxPublisher(outboxRepository, (id, body) -> {
			keys.add(id.toString());
			if (attempts.incrementAndGet() == 1) {
				throw new IllegalStateException("down");
			}
			assertThat(body).contains(eventId.toString());
			assertThat(jsonMapper.readTree(body).path("admission").asString()).isEqualTo("PUBLIC");
		}, outboxProperties, metrics);

		ClaimedOutbox claimed = outboxRepository.claimForCall(callId, 10, Instant.now().minusSeconds(30)).get(0);
		publisher.deliver(claimed);
		assertThat(status(eventId)).isEqualTo("FAILED");
		assertThat(attempts(eventId)).isEqualTo(1);

		ClaimedOutbox retry = outboxRepository.claimForCall(callId, 10, Instant.now().minusSeconds(30)).get(0);
		publisher.deliver(retry);
		assertThat(status(eventId)).isEqualTo("PUBLISHED");
		assertThat(attempts(eventId)).isEqualTo(2);
		assertThat(keys).containsExactly(callId.toString(), callId.toString());
		assertThat(outboxRepository.claimForCall(callId, 10, Instant.now().plusSeconds(5))).isEmpty();
	}

	@Test
	void staleClaimCanBeRetriedWithoutASecondRow() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		post(event(eventId, callId, "AGENT_RESPONSE", 3, "{}"));

		ClaimedOutbox claimed = outboxRepository.claimForCall(callId, 10, Instant.now().minusSeconds(30)).get(0);
		ClaimedOutbox again = outboxRepository.claimForCall(callId, 10, Instant.now().plusSeconds(5)).get(0);

		assertThat(again.outboxId()).isEqualTo(claimed.outboxId());
		assertThat(again.eventId()).isEqualTo(eventId);
		assertThat(again.attemptCount()).isEqualTo(claimed.attemptCount() + 1);
		outboxRepository.markPublished(again.outboxId());
		assertThat(outboxRepository.claimForCall(callId, 10, Instant.now().plusSeconds(5))).isEmpty();
	}

	@Test
	void concurrentPublishersDoNotClaimTheSameRow() throws Exception {
		UUID callId = UUID.randomUUID();
		List<UUID> eventIds = new ArrayList<>();
		for (int index = 0; index < 8; index++) {
			UUID eventId = UUID.randomUUID();
			eventIds.add(eventId);
			post(event(eventId, callId, "CUSTOMER_MESSAGE", index, "{}"));
		}
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch hold = new CountDownLatch(1);
		try {
			List<Future<List<UUID>>> futures = List.of(
					pool.submit(() -> claimWhileHolding(callId, ready, hold)),
					pool.submit(() -> claimWhileHolding(callId, ready, hold)));
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			hold.countDown();
			List<UUID> first = futures.get(0).get(10, TimeUnit.SECONDS);
			List<UUID> second = futures.get(1).get(10, TimeUnit.SECONDS);
			assertThat(second).allSatisfy(id -> assertThat(first).doesNotContain(id));
			assertThat(List.copyOf(concat(first, second))).containsExactlyInAnyOrderElementsOf(eventIds);
		}
		finally {
			hold.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	void duplicateDeliveryDoesNotProcessTwice() {
		Stored stored = acceptOne();
		String raw = envelope(stored.eventId()).toString();

		Delivery first = eventProcessingService.handle(raw);
		Delivery second = eventProcessingService.handle(raw);

		assertThat(first.kind()).isEqualTo(Delivery.Kind.COMPLETED);
		assertThat(second.kind()).isEqualTo(Delivery.Kind.DUPLICATE);
		assertThat(stepCount(stored.eventId(), "COMPLETED")).isEqualTo(1);
	}

	@Test
	void transientFailureIsRecordedAndALaterAttemptCompletesOnce() {
		Stored stored = acceptOne();
		String raw = envelope(stored.eventId()).toString();
		eventProcessingService.failNext(stored.eventId(), new DataAccessResourceFailureException("db"));

		Delivery failed = eventProcessingService.handle(raw);
		Delivery completed = eventProcessingService.handle(raw);

		assertThat(failed.kind()).isEqualTo(Delivery.Kind.RETRY);
		assertThat(failed.attempts()).isEqualTo(1);
		assertThat(completed.kind()).isEqualTo(Delivery.Kind.COMPLETED);
		assertThat(stepCount(stored.eventId(), "COMPLETED")).isEqualTo(1);
		assertThat(stepCount(stored.eventId(), "FAILED")).isEqualTo(1);
	}

	@Test
	void outOfOrderEventWaitsForThePrecedingSequence() {
		UUID callId = UUID.randomUUID();
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		post(event(first, callId, "CALL_STARTED", 1, "{}"));
		post(event(second, callId, "CALL_ENDED", 2, "{}"));
		String secondRaw = envelope(second).toString();
		String firstRaw = envelope(first).toString();

		Delivery early = eventProcessingService.handle(secondRaw);
		assertThat(early.kind()).isEqualTo(Delivery.Kind.DEFERRED);
		assertThat(early.category()).isEqualTo("SEQUENCE_NOT_READY");
		assertThat(processingStatus(second)).isEqualTo("DEFERRED");

		Delivery leading = eventProcessingService.handle(firstRaw);
		assertThat(leading.kind()).isEqualTo(Delivery.Kind.COMPLETED);
		assertThat(processingStatus(second)).isEqualTo("COMPLETED");
		assertThat(completedAt(first)).isBeforeOrEqualTo(completedAt(second));
	}

	@Test
	void missingSequenceIsDeferredInsteadOfBeingTreatedAsReady() {
		UUID callId = UUID.randomUUID();
		UUID present = UUID.randomUUID();
		UUID later = UUID.randomUUID();
		post(event(present, callId, "CALL_STARTED", 1, "{}"));
		post(event(later, callId, "CALL_ENDED", 3, "{}"));
		eventProcessingService.handle(envelope(present).toString());

		Delivery gap = eventProcessingService.handle(envelope(later).toString());

		assertThat(gap.kind()).isEqualTo(Delivery.Kind.DEFERRED);
		assertThat(gap.category()).isEqualTo("SEQUENCE_GAP");
		assertThat(processingStatus(later)).isEqualTo("DEFERRED");
		assertThat(processingStatus(present)).isEqualTo("COMPLETED");
	}

	private List<UUID> claimWhileHolding(UUID callId, CountDownLatch ready, CountDownLatch hold) {
		return transactionTemplate.execute(status -> {
			List<UUID> ids = outboxRepository.claimForCall(callId, 8, Instant.now().minusSeconds(30)).stream()
					.map(ClaimedOutbox::eventId)
					.toList();
			ready.countDown();
			try {
				assertThat(hold.await(10, TimeUnit.SECONDS)).isTrue();
			}
			catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(exception);
			}
			return ids;
		});
	}

	private Stored acceptOne() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		post(event(eventId, callId, "CALL_STARTED", 1, "{}"));
		return new Stored(eventId, callId);
	}

	private JsonNode envelope(UUID eventId) {
		String json = jdbcClient.sql("SELECT CAST(envelope AS text) FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
		return jsonMapper.readTree(json);
	}

	private String status(UUID eventId) {
		return jdbcClient.sql("SELECT status FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
	}

	private int attempts(UUID eventId) {
		return jdbcClient.sql("SELECT attempt_count FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(Integer.class)
				.single();
	}

	private String processingStatus(UUID eventId) {
		return jdbcClient.sql("""
				SELECT status FROM processed_events WHERE event_id = :id
				""")
				.param("id", eventId)
				.query(String.class)
				.single();
	}

	private Instant completedAt(UUID eventId) {
		return jdbcClient.sql("""
				SELECT recorded_at FROM event_processing_log
				WHERE event_id = :id AND step = 'COMPLETED'
				""")
				.param("id", eventId)
				.query(java.time.OffsetDateTime.class)
				.single()
				.toInstant();
	}

	private long stepCount(UUID eventId, String step) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM event_processing_log
				WHERE event_id = :id AND step = :step
				""")
				.param("id", eventId)
				.param("step", step)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long countOutbox(UUID eventId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long countEvents(UUID eventId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM call_events WHERE event_id = :id")
				.param("id", eventId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private ResponseEntity<String> post(String json) {
		return send("/api/v1/events", json);
	}

	private ResponseEntity<String> postExecute(String json) {
		return send("/api/v1/safety/execute", json);
	}

	private ResponseEntity<String> send(String path, String json) {
		try {
			return client.post()
					.uri(path)
					.contentType(MediaType.APPLICATION_JSON)
					.body(json)
					.retrieve()
					.toEntity(String.class);
		}
		catch (RestClientResponseException exception) {
			return ResponseEntity.status(exception.getStatusCode()).body(exception.getResponseBodyAsString());
		}
	}

	private static List<UUID> concat(List<UUID> first, List<UUID> second) {
		List<UUID> all = new ArrayList<>(first);
		all.addAll(second);
		return all;
	}

	private static String event(UUID eventId, UUID callId, String eventType, long sequenceNumber, String payload) {
		return """
				{
				  "eventId": "%s",
				  "callId": "%s",
				  "customerReference": "cust-100",
				  "eventType": "%s",
				  "sequenceNumber": %d,
				  "occurredAt": "%s",
				  "payload": %s
				}
				""".formatted(eventId, callId, eventType, sequenceNumber, OCCURRED_AT, payload);
	}

	private record Stored(UUID eventId, UUID callId) {
	}

}
