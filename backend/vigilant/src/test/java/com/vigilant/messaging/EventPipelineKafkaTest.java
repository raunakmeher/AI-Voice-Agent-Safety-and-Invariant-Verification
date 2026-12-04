package com.vigilant.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.utils.Utils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.ingestion.persistence.StoredCallEventRow;
import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@EmbeddedKafka(
		count = 1,
		partitions = 4,
		topics = {"vigilant.events", "vigilant.events.dlq"},
		bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext
class EventPipelineKafkaTest extends PostgresIntegrationSupport {

	private static final Instant OCCURRED_AT = Instant.parse("2026-12-04T10:15:30.123456Z");

	@DynamicPropertySource
	static void kafka(DynamicPropertyRegistry registry) {
		registry.add("spring.kafka.bootstrap-servers", () -> System.getProperty("spring.embedded.kafka.brokers"));
		registry.add("spring.kafka.listener.auto-startup", () -> "true");
		registry.add("spring.kafka.admin.auto-create", () -> "true");
		registry.add("vigilant.outbox.publisher-enabled", () -> "true");
		registry.add("vigilant.processing.retry-enabled", () -> "true");
		registry.add("vigilant.outbox.poll-interval-ms", () -> "100");
		registry.add("vigilant.outbox.batch-size", () -> "100");
		registry.add("vigilant.processing.retry-interval-ms", () -> "200");
		registry.add("vigilant.messaging.retry-delay-ms", () -> "200");
		registry.add("vigilant.messaging.max-attempts", () -> "3");
		registry.add("vigilant.messaging.max-deferrals", () -> "100");
		registry.add("vigilant.messaging.concurrency", () -> "2");
		registry.add("management.health.kafka.enabled", () -> "false");
	}

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private CallEventRepository callEventRepository;

	@Autowired
	private EventProcessingService eventProcessingService;

	@Autowired
	private KafkaTemplate<String, String> kafkaTemplate;

	@Autowired
	private KafkaListenerEndpointRegistry registry;

	private KafkaConsumer<String, String> dlqConsumer;

	@BeforeEach
	void setUp() {
		eventProcessingService.clearFault();
		dlqConsumer = dlqConsumer();
	}

	@AfterEach
	void tearDown() {
		eventProcessingService.clearFault();
		if (dlqConsumer != null) {
			dlqConsumer.close();
		}
	}

	@Test
	void publishedEventIsProcessedAndASecondCopyIsNotProcessedAgain() throws Exception {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		insertEvent(eventId, callId, "CALL_STARTED", 1, false);
		String raw = envelope(eventId);

		kafkaTemplate.send("vigilant.events", callId.toString(), raw).get(10, java.util.concurrent.TimeUnit.SECONDS);
		awaitStatus(eventId, "COMPLETED");
		kafkaTemplate.send("vigilant.events", callId.toString(), raw).get(10, java.util.concurrent.TimeUnit.SECONDS);
		awaitStep(eventId, "DUPLICATE");

		assertThat(stepCount(eventId, "COMPLETED")).isEqualTo(1);
	}

	@Test
	void restartDoesNotProcessACommittedEventAgain() throws Exception {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		insertEvent(eventId, callId, "AGENT_RESPONSE", 1, false);
		kafkaTemplate.send("vigilant.events", callId.toString(), envelope(eventId))
				.get(10, java.util.concurrent.TimeUnit.SECONDS);
		awaitStatus(eventId, "COMPLETED");

		for (MessageListenerContainer container : registry.getListenerContainers()) {
			container.stop();
		}
		awaitStopped();
		for (MessageListenerContainer container : registry.getListenerContainers()) {
			container.start();
		}
		awaitRunning();
		Thread.sleep(1000);

		assertThat(stepCount(eventId, "COMPLETED")).isEqualTo(1);
		assertThat(stepCount(eventId, "DUPLICATE")).isZero();
	}

	@Test
	void invalidEnvelopeIsDeadLetteredWithoutAStackTrace() throws Exception {
		kafkaTemplate.send("vigilant.events", UUID.randomUUID().toString(), "{\"envelopeVersion\":99}")
				.get(10, java.util.concurrent.TimeUnit.SECONDS);

		String deadLetter = awaitDlq(value -> value.contains("INVALID_ENVELOPE") && value.contains("\"envelopeVersion\":99"));
		assertThat(deadLetter).doesNotContain("at com.vigilant", "SQLException", "Exception");
	}

	@Test
	void transientFailuresAreRetriedThenDeadLettered() throws Exception {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		insertEvent(eventId, callId, "CALL_STARTED", 1, false);
		eventProcessingService.failAlways(eventId, new DataAccessResourceFailureException("db"));

		kafkaTemplate.send("vigilant.events", callId.toString(), envelope(eventId))
				.get(10, java.util.concurrent.TimeUnit.SECONDS);

		String deadLetter = awaitDlq(value -> value.contains(eventId.toString()) && value.contains("TRANSIENT_FAILURE"));
		assertThat(jsonMapper.readTree(deadLetter).path("attemptCount").asInt()).isGreaterThanOrEqualTo(3);
		assertThat(deadLetter).doesNotContain("at com.vigilant", "SQLException");
		awaitStatus(eventId, "EXHAUSTED");
		assertThat(stepCount(eventId, "COMPLETED")).isZero();
	}

	@Test
	void sameCallKeepsLogicalOrderAndAGapDoesNotBlockAnotherCallOnThePartition() throws Exception {
		UUID blockedCall = UUID.randomUUID();
		UUID otherCall = samePartitionAs(blockedCall);
		UUID leading = UUID.randomUUID();
		UUID trailing = UUID.randomUUID();
		UUID otherEvent = UUID.randomUUID();
		insertEvent(leading, blockedCall, "CALL_STARTED", 1, false);
		insertEvent(trailing, blockedCall, "CALL_ENDED", 2, false);
		insertEvent(otherEvent, otherCall, "CALL_STARTED", 1, false);

		kafkaTemplate.send("vigilant.events", blockedCall.toString(), envelope(trailing))
				.get(10, java.util.concurrent.TimeUnit.SECONDS);
		awaitStatus(trailing, "DEFERRED");
		kafkaTemplate.send("vigilant.events", otherCall.toString(), envelope(otherEvent))
				.get(10, java.util.concurrent.TimeUnit.SECONDS);
		awaitStatus(otherEvent, "COMPLETED");
		assertThat(status(trailing)).isEqualTo("DEFERRED");

		kafkaTemplate.send("vigilant.events", blockedCall.toString(), envelope(leading))
				.get(10, java.util.concurrent.TimeUnit.SECONDS);
		awaitStatus(leading, "COMPLETED");
		awaitStatus(trailing, "COMPLETED");
		assertThat(completedAt(leading)).isBeforeOrEqualTo(completedAt(trailing));
	}

	@Test
	void duplicateSequenceIsRejected() throws Exception {
		UUID stored = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		UUID conflicting = UUID.randomUUID();
		insertEvent(stored, callId, "CALL_STARTED", 4, false);
		String raw = envelope(stored).replace(stored.toString(), conflicting.toString());

		kafkaTemplate.send("vigilant.events", callId.toString(), raw)
				.get(10, java.util.concurrent.TimeUnit.SECONDS);

		awaitDlq(value -> value.contains(conflicting.toString()) && value.contains("DUPLICATE_SEQUENCE"));
		assertThat(countProcessed(conflicting)).isZero();
	}

	@Test
	void ingestionReachesTheConsumerThroughTheOutbox() throws Exception {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		insertEvent(eventId, callId, "DISCLOSURE_PROVIDED", 1, true);
		awaitOutbox(eventId, "PUBLISHED");
		awaitStatus(eventId, "COMPLETED");
		assertThat(kafkaTemplate).isNotNull();
	}

	private void insertEvent(UUID eventId, UUID callId, String eventType, long sequenceNumber, boolean publish) {
		jdbcClient.sql("""
				INSERT INTO call_events (
				    event_id, call_id, customer_reference, event_type, sequence_number, occurred_at, payload
				) VALUES (
				    :eventId, :callId, 'cust-100', :eventType, :sequenceNumber, :occurredAt, CAST('{}' AS jsonb)
				)
				""")
				.param("eventId", eventId)
				.param("callId", callId)
				.param("eventType", eventType)
				.param("sequenceNumber", sequenceNumber)
				.param("occurredAt", OffsetDateTime.ofInstant(OCCURRED_AT, ZoneOffset.UTC))
				.update();
		jdbcClient.sql("""
				INSERT INTO event_outbox (
				    outbox_id, event_id, call_id, sequence_number, event_type, envelope, status, attempt_count, published_at
				) VALUES (
				    :outboxId, :eventId, :callId, :sequenceNumber, :eventType, CAST(:envelope AS jsonb), :status, 0,
				    CASE WHEN :status = 'PUBLISHED' THEN CURRENT_TIMESTAMP ELSE NULL END
				)
				""")
				.param("outboxId", UUID.randomUUID())
				.param("eventId", eventId)
				.param("callId", callId)
				.param("sequenceNumber", sequenceNumber)
				.param("eventType", eventType)
				.param("envelope", envelope(eventId))
				.param("status", publish ? "PENDING" : "PUBLISHED")
				.update();
	}

	private String envelope(UUID eventId) {
		StoredCallEventRow row = callEventRepository.findStoredByEventId(eventId).orElseThrow();
		Map<String, Object> payload = jsonMapper.readValue(row.payloadJson(), new TypeReference<LinkedHashMap<String, Object>>() {
		});
		return new EventEnvelope(
				EventEnvelope.VERSION,
				row.eventId(),
				row.callId(),
				row.sequenceNumber(),
				row.eventType(),
				row.occurredAt(),
				row.receivedAt(),
				null,
				row.admission(),
				payload).toJson(jsonMapper);
	}

	private UUID samePartitionAs(UUID callId) {
		int partition = partition(callId.toString());
		for (int attempt = 0; attempt < 1000; attempt++) {
			UUID candidate = UUID.randomUUID();
			if (partition(candidate.toString()) == partition) {
				return candidate;
			}
		}
		throw new IllegalStateException("Could not find a call id for partition " + partition);
	}

	private static int partition(String key) {
		return Utils.toPositive(Utils.murmur2(key.getBytes(StandardCharsets.UTF_8))) % 4;
	}

	private void awaitStatus(UUID eventId, String expected) throws InterruptedException {
		awaitTrue(() -> expected.equals(status(eventId)));
	}

	private void awaitOutbox(UUID eventId, String expected) throws InterruptedException {
		awaitTrue(() -> expected.equals(outboxStatus(eventId)));
	}

	private void awaitStep(UUID eventId, String step) throws InterruptedException {
		awaitTrue(() -> stepCount(eventId, step) > 0);
	}

	private String awaitDlq(java.util.function.Predicate<String> match) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (System.nanoTime() < deadline) {
			ConsumerRecords<String, String> records = dlqConsumer.poll(Duration.ofMillis(200));
			for (var record : records) {
				if (match.test(record.value())) {
					return record.value();
				}
			}
		}
		throw new AssertionError("Dead letter was not published");
	}

	private void awaitTrue(java.util.function.BooleanSupplier condition) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (System.nanoTime() < deadline) {
			if (condition.getAsBoolean()) {
				return;
			}
			Thread.sleep(100);
		}
		throw new AssertionError("Condition was not met");
	}

	private void awaitStopped() throws InterruptedException {
		awaitTrue(() -> registry.getListenerContainers().stream().noneMatch(MessageListenerContainer::isRunning));
	}

	private void awaitRunning() throws InterruptedException {
		awaitTrue(() -> registry.getListenerContainers().stream().allMatch(MessageListenerContainer::isRunning));
	}

	private String status(UUID eventId) {
		List<String> values = jdbcClient.sql("SELECT status FROM processed_events WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.list();
		return values.isEmpty() ? null : values.get(0);
	}

	private String outboxStatus(UUID eventId) {
		return jdbcClient.sql("SELECT status FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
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

	private long countProcessed(UUID eventId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM processed_events WHERE event_id = :id")
				.param("id", eventId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private Instant completedAt(UUID eventId) {
		return jdbcClient.sql("""
				SELECT recorded_at FROM event_processing_log
				WHERE event_id = :id AND step = 'COMPLETED'
				""")
				.param("id", eventId)
				.query(OffsetDateTime.class)
				.single()
				.toInstant();
	}

	private KafkaConsumer<String, String> dlqConsumer() {
		Properties properties = new Properties();
		properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, System.getProperty("spring.embedded.kafka.brokers"));
		properties.put(ConsumerConfig.GROUP_ID_CONFIG, "dlq-observer-" + UUID.randomUUID());
		properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		KafkaConsumer<String, String> consumer = new KafkaConsumer<>(properties);
		consumer.subscribe(List.of("vigilant.events.dlq"));
		return consumer;
	}

}
