package com.vigilant.reliability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

import com.vigilant.ingestion.trusted.TrustedConsent;
import com.vigilant.ingestion.trusted.TrustedConsent.Kind;
import com.vigilant.ingestion.trusted.TrustedConsent.Method;
import com.vigilant.ingestion.trusted.TrustedConsentWriter;
import com.vigilant.support.PostgresIntegrationSupport;
import com.vigilant.verification.schedule.VerificationWorker;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@EmbeddedKafka(
		count = 1,
		partitions = 4,
		topics = {"vigilant.events", "vigilant.events.dlq"},
		bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext
class SystemLifecycleKafkaTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456Z";

	@DynamicPropertySource
	static void kafka(DynamicPropertyRegistry registry) {
		registry.add("spring.kafka.bootstrap-servers", () -> System.getProperty("spring.embedded.kafka.brokers"));
		registry.add("spring.kafka.listener.auto-startup", () -> "true");
		registry.add("spring.kafka.admin.auto-create", () -> "true");
		registry.add("vigilant.outbox.publisher-enabled", () -> "true");
		registry.add("vigilant.processing.retry-enabled", () -> "true");
		registry.add("vigilant.outbox.poll-interval-ms", () -> "100");
		registry.add("vigilant.processing.retry-interval-ms", () -> "200");
		registry.add("management.health.kafka.enabled", () -> "false");
	}

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private TrustedConsentWriter trustedConsentWriter;

	@Autowired
	private VerificationWorker verificationWorker;

	@Autowired
	private KafkaTemplate<String, String> kafkaTemplate;

	@Autowired
	private KafkaListenerEndpointRegistry listenerRegistry;

	private RestClient client;

	@BeforeEach
	void setUp() throws InterruptedException {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
		awaitTrue(this::listenerAssigned);
	}

	@Test
	void compliantCallIsPublishedProcessedAndAudited() throws Exception {
		UUID callId = UUID.randomUUID();
		UUID started = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		post(event(started, callId, "CALL_STARTED", 0, "{}"));
		trustedConsentWriter.record(new TrustedConsent(
				UUID.randomUUID(), callId, "cust-100", 1, Instant.parse(OCCURRED_AT), UUID.randomUUID(),
				Kind.GRANT, List.of("balance-inquiry"), Method.VERBAL, "2026-01", List.of(started)));
		post(event(UUID.randomUUID(), callId, "DISCLOSURE_PROVIDED", 2, """
				{"schemaVersion":"vigilant.transcript.v1","source":"SIMULATED","correlationId":"%s","disclosureId":"recording-and-balance","text":"This call is recorded and a balance inquiry will be performed.","policyVersion":"2026-01"}
				""".formatted(actionId)));
		var execution = client.post()
				.uri("/api/v1/safety/execute")
				.contentType(MediaType.APPLICATION_JSON)
				.body("""
						{"executionId":"%s","callId":"%s","actionId":"%s","toolName":"getAvailableBalance","arguments":{"accountRef":"primary"}}
						""".formatted(UUID.randomUUID(), callId, actionId))
				.retrieve()
				.toEntity(String.class);
		assertThat(execution.getStatusCode().value()).isEqualTo(201);
		long next = jdbcClient.sql("SELECT MAX(sequence_number) FROM call_events WHERE call_id = :id")
				.param("id", callId)
				.query(Long.class)
				.single() + 1;
		post(event(UUID.randomUUID(), callId, "CALL_ENDED", next, "{}"));

		awaitTrue(() -> processed(callId) == eventCount(callId) && unpublished(callId) == 0);
		for (int attempt = 0; attempt < 10 && automaticRuns(callId) == 0; attempt++) {
			verificationWorker.runOnce();
		}

		JsonNode audit = jsonMapper.readTree(client.get()
				.uri("/api/v1/verifications/calls/" + callId)
				.retrieve()
				.body(String.class));
		assertThat(audit.path("auditStatus").asString()).as(audit.toString()).isEqualTo("COMPLIANT");
		assertThat(audit.path("triggerSource").asString()).isEqualTo("AUTOMATIC");
		assertThat(audit.toString()).doesNotContain("cust-100").doesNotContain("sim-balance");
	}

	@Test
	void duplicateKafkaDeliveryProducesOneCompletedOutcome() throws Exception {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		post(event(eventId, callId, "CALL_STARTED", 0, "{}"));
		awaitTrue(() -> "COMPLETED".equals(processingStatus(eventId)));
		String raw = jdbcClient.sql("SELECT CAST(envelope AS text) FROM event_outbox WHERE event_id = :id")
				.param("id", eventId)
				.query(String.class)
				.single();
		kafkaTemplate.send("vigilant.events", callId.toString(), raw).get();
		awaitTrue(() -> duplicateSteps(eventId) >= 1);
		assertThat(completedSteps(eventId)).isEqualTo(1);
		assertThat(processingStatus(eventId)).isEqualTo("COMPLETED");
	}

	private boolean listenerAssigned() {
		if (listenerRegistry.getListenerContainers().isEmpty()) {
			return false;
		}
		for (MessageListenerContainer container : listenerRegistry.getListenerContainers()) {
			if (!container.isRunning() || container.getAssignedPartitions() == null
					|| container.getAssignedPartitions().isEmpty()) {
				return false;
			}
		}
		return true;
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

	private long processed(UUID callId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM processed_events
				WHERE call_id = :id AND status = 'COMPLETED' AND consumer_name = 'vigilant.event-processor'
				""")
				.param("id", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long eventCount(UUID callId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM call_events WHERE call_id = :id")
				.param("id", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long unpublished(UUID callId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM event_outbox
				WHERE call_id = :id AND status <> 'PUBLISHED'
				""")
				.param("id", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long automaticRuns(UUID callId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM verification_runs
				WHERE call_id = :id AND trigger_source = 'AUTOMATIC'
				""")
				.param("id", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private String processingStatus(UUID eventId) {
		return jdbcClient.sql("""
				SELECT status FROM processed_events
				WHERE event_id = :id AND consumer_name = 'vigilant.event-processor'
				""")
				.param("id", eventId)
				.query(String.class)
				.optional()
				.orElse("");
	}

	private long duplicateSteps(UUID eventId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM event_processing_log
				WHERE event_id = :id AND step = 'DUPLICATE'
				""")
				.param("id", eventId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private long completedSteps(UUID eventId) {
		Long count = jdbcClient.sql("""
				SELECT COUNT(*) FROM event_processing_log
				WHERE event_id = :id AND step = 'COMPLETED'
				""")
				.param("id", eventId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	private void post(String body) {
		var response = client.post()
				.uri("/api/v1/events")
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.toEntity(String.class);
		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
	}

	private static String event(UUID eventId, UUID callId, String eventType, long sequence, String payload) {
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
				""".formatted(eventId, callId, eventType, sequence, OCCURRED_AT, payload);
	}

}
