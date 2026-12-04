package com.vigilant.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.vigilant.ingestion.domain.EventType;
import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EventIngestionApiTest extends PostgresIntegrationSupport {

	private static final String OCCURRED_AT = "2026-12-04T10:15:30.123456789Z";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private JsonMapper jsonMapper;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void acceptsEventAndPersistsIt() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String body = eventJson(eventId, callId, "cust-100", "CALL_STARTED", 1, OCCURRED_AT,
				"{\"channel\":\"voice\",\"disclosed\":true,\"amount\":12.5}");

		ResponseEntity<String> response = post(body);

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
		assertThat(response.getHeaders().getContentType().toString()).contains("application/json");
		JsonNode json = jsonMapper.readTree(response.getBody());
		assertThat(json.path("eventId").asString()).isEqualTo(eventId.toString());
		assertThat(json.path("status").asString()).isEqualTo("ACCEPTED");
		assertThat(json.path("message").asString()).isEqualTo("Event accepted");

		StoredCallEvent stored = find(eventId);
		assertThat(stored.callId()).isEqualTo(callId);
		assertThat(stored.customerReference()).isEqualTo("cust-100");
		assertThat(stored.eventType()).isEqualTo("CALL_STARTED");
		assertThat(stored.sequenceNumber()).isEqualTo(1);
		assertThat(stored.occurredAt()).isEqualTo(Instant.parse(OCCURRED_AT).truncatedTo(ChronoUnit.MICROS));
		assertThat(stored.receivedAt()).isNotNull();
		assertThat(jsonMapper.readTree(stored.payload())).isEqualTo(
				jsonMapper.readTree("{\"channel\":\"voice\",\"disclosed\":true,\"amount\":12.5}"));
		assertThat(countByEventId(eventId)).isEqualTo(1);
	}

	@Test
	void acceptsEveryEventType() {
		UUID callId = UUID.randomUUID();
		EventType[] types = EventType.values();
		for (int index = 0; index < types.length; index++) {
			UUID eventId = UUID.randomUUID();
			ResponseEntity<String> response = post(eventJson(
					eventId, callId, "cust-types", types[index].name(), index, OCCURRED_AT, "{}"));
			assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
			assertThat(find(eventId).eventType()).isEqualTo(types[index].name());
		}
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidRequests")
	void rejectsInvalidRequest(String name, String body, String field) {
		ResponseEntity<String> response = post(body);

		assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(400);
		if (field != null) {
			assertThat(response.getBody()).contains(field);
		}
		assertThat(response.getBody())
				.doesNotContain("PSQLException", "call_events", "org.postgresql", "at com.vigilant");
	}

	@Test
	void identicalDuplicateReturnsOkAndKeepsASingleRow() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String body = eventJson(eventId, callId, "cust-dup", "CUSTOMER_MESSAGE", 4, OCCURRED_AT,
				"{\"text\":\"hello\"}");

		ResponseEntity<String> first = post(body);
		StoredCallEvent stored = find(eventId);
		ResponseEntity<String> second = post(body);

		assertThat(first.getStatusCode().value()).isEqualTo(202);
		assertThat(second.getStatusCode().value()).as(second.getBody()).isEqualTo(200);
		JsonNode json = jsonMapper.readTree(second.getBody());
		assertThat(json.path("eventId").asString()).isEqualTo(eventId.toString());
		assertThat(json.path("status").asString()).isEqualTo("DUPLICATE");
		assertThat(json.path("message").asString()).isEqualTo("Identical event already ingested");
		assertThat(countByEventId(eventId)).isEqualTo(1);
		assertThat(find(eventId).receivedAt()).isEqualTo(stored.receivedAt());
	}

	@Test
	void reorderedPayloadIsAnIdenticalDuplicate() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String first = eventJson(eventId, callId, "cust-order", "AGENT_RESPONSE", 2, OCCURRED_AT,
				"{\"b\":1,\"a\":2}");
		String second = eventJson(eventId, callId, "cust-order", "AGENT_RESPONSE", 2, OCCURRED_AT,
				"{\"a\":2,\"b\":1}");

		assertThat(post(first).getStatusCode().value()).isEqualTo(202);
		ResponseEntity<String> duplicate = post(second);
		assertThat(duplicate.getStatusCode().value()).as(duplicate.getBody()).isEqualTo(200);
		assertThat(countByEventId(eventId)).isEqualTo(1);
	}

	@Test
	void sameEventIdWithDifferentPayloadReturnsConflict() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String original = eventJson(eventId, callId, "cust-conflict", "DISCLOSURE_PROVIDED", 3, OCCURRED_AT,
				"{\"script\":\"standard-disclosure\"}");
		String changed = eventJson(eventId, callId, "cust-conflict", "DISCLOSURE_PROVIDED", 3, OCCURRED_AT,
				"{\"script\":\"different-disclosure\"}");

		assertThat(post(original).getStatusCode().value()).isEqualTo(202);
		ResponseEntity<String> conflict = post(changed);

		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(conflict.getBody()).contains("different content");
		assertThat(conflict.getBody()).doesNotContain("different-disclosure", "standard-disclosure", "PSQLException");
		assertThat(jsonMapper.readTree(find(eventId).payload()).path("script").asString())
				.isEqualTo("standard-disclosure");
		assertThat(countByEventId(eventId)).isEqualTo(1);
	}

	@Test
	void sameEventIdWithDifferentSequenceReturnsConflict() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		assertThat(post(eventJson(eventId, callId, "cust-seq", "TOOL_REQUESTED", 5, OCCURRED_AT, "{}"))
				.getStatusCode().value()).isEqualTo(202);

		ResponseEntity<String> conflict = post(eventJson(
				eventId, callId, "cust-seq", "TOOL_REQUESTED", 6, OCCURRED_AT, "{}"));

		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(find(eventId).sequenceNumber()).isEqualTo(5);
		assertThat(countByCall(callId)).isEqualTo(1);
	}

	@Test
	void duplicateSequenceNumberForSameCallReturnsConflict() {
		UUID callId = UUID.randomUUID();
		UUID firstEvent = UUID.randomUUID();
		UUID secondEvent = UUID.randomUUID();

		assertThat(post(eventJson(firstEvent, callId, "cust-call", "CALL_STARTED", 1, OCCURRED_AT, "{}"))
				.getStatusCode().value()).isEqualTo(202);
		ResponseEntity<String> conflict = post(eventJson(
				secondEvent, callId, "cust-call", "CALL_ENDED", 1, OCCURRED_AT, "{}"));

		assertThat(conflict.getStatusCode().value()).as(conflict.getBody()).isEqualTo(409);
		assertThat(conflict.getBody()).contains("Sequence number 1");
		assertThat(conflict.getBody()).doesNotContain("PSQLException", "uq_call_events");
		assertThat(countByEventId(secondEvent)).isZero();
		assertThat(countByCall(callId)).isEqualTo(1);
	}

	@Test
	void sameSequenceNumberOnDifferentCallsIsAllowed() {
		UUID firstCall = UUID.randomUUID();
		UUID secondCall = UUID.randomUUID();

		ResponseEntity<String> first = post(eventJson(
				UUID.randomUUID(), firstCall, "cust-a", "CALL_STARTED", 1, OCCURRED_AT, "{}"));
		ResponseEntity<String> second = post(eventJson(
				UUID.randomUUID(), secondCall, "cust-b", "CALL_STARTED", 1, OCCURRED_AT, "{}"));

		assertThat(first.getStatusCode().value()).isEqualTo(202);
		assertThat(second.getStatusCode().value()).isEqualTo(202);
	}

	@Test
	@Timeout(60)
	void concurrentIdenticalSubmissionsCreateOneRow() throws Exception {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String body = eventJson(eventId, callId, "cust-race", "CONSENT_GRANTED", 8, OCCURRED_AT,
				"{\"source\":\"ivr\"}");

		List<ResponseEntity<String>> responses = submitConcurrently(12, body);

		long accepted = responses.stream().filter(response -> response.getStatusCode().value() == 202).count();
		long duplicates = responses.stream().filter(response -> response.getStatusCode().value() == 200).count();
		assertThat(accepted).isEqualTo(1);
		assertThat(duplicates).isEqualTo(responses.size() - 1);
		assertThat(countByEventId(eventId)).isEqualTo(1);
		assertThat(find(eventId).customerReference()).isEqualTo("cust-race");
	}

	@Test
	@Timeout(60)
	void concurrentSequenceConflictsAllowOnlyOneEvent() throws Exception {
		UUID callId = UUID.randomUUID();
		int threads = 8;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
			for (int index = 0; index < threads; index++) {
				UUID eventId = UUID.randomUUID();
				String body = eventJson(eventId, callId, "cust-seq-race", "TOOL_EXECUTED", 9, OCCURRED_AT,
						"{\"attempt\":" + index + "}");
				futures.add(pool.submit(() -> {
					ready.countDown();
					assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
					return post(body);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			long accepted = 0;
			long conflicts = 0;
			for (Future<ResponseEntity<String>> future : futures) {
				ResponseEntity<String> response = future.get(30, TimeUnit.SECONDS);
				int status = response.getStatusCode().value();
				if (status == 202) {
					accepted++;
				}
				else if (status == 409) {
					conflicts++;
					assertThat(response.getBody()).doesNotContain("PSQLException", "duplicate key");
				}
				else {
					throw new AssertionError("Unexpected status " + status + " body " + response.getBody());
				}
			}
			assertThat(accepted).isEqualTo(1);
			assertThat(conflicts).isEqualTo(threads - 1);
			assertThat(countByCall(callId)).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	private List<ResponseEntity<String>> submitConcurrently(int threads, String body) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
			for (int index = 0; index < threads; index++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
					return post(body);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<ResponseEntity<String>> responses = new ArrayList<>();
			for (Future<ResponseEntity<String>> future : futures) {
				responses.add(future.get(30, TimeUnit.SECONDS));
			}
			return responses;
		}
		finally {
			pool.shutdownNow();
		}
	}

	private ResponseEntity<String> post(String json) {
		try {
			return client.post()
					.uri("/api/v1/events")
					.contentType(MediaType.APPLICATION_JSON)
					.body(json)
					.retrieve()
					.toEntity(String.class);
		}
		catch (RestClientResponseException exception) {
			return ResponseEntity.status(exception.getStatusCode())
					.headers(exception.getResponseHeaders())
					.body(exception.getResponseBodyAsString());
		}
	}

	private StoredCallEvent find(UUID eventId) {
		return jdbcClient.sql("""
				SELECT event_id, call_id, customer_reference, event_type, sequence_number,
				       occurred_at, CAST(payload AS text) AS payload_text, received_at
				FROM call_events
				WHERE event_id = :eventId
				""")
				.param("eventId", eventId)
				.query((rs, row) -> new StoredCallEvent(
						rs.getObject("event_id", UUID.class),
						rs.getObject("call_id", UUID.class),
						rs.getString("customer_reference"),
						rs.getString("event_type"),
						rs.getLong("sequence_number"),
						rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
						rs.getString("payload_text"),
						rs.getObject("received_at", OffsetDateTime.class).toInstant()))
				.single();
	}

	private long countByEventId(UUID eventId) {
		return count("SELECT COUNT(*) FROM call_events WHERE event_id = :id", eventId);
	}

	private long countByCall(UUID callId) {
		return count("SELECT COUNT(*) FROM call_events WHERE call_id = :id", callId);
	}

	private long count(String sql, UUID id) {
		Long count = jdbcClient.sql(sql).param("id", id).query(Long.class).single();
		return count == null ? 0L : count;
	}

	private static Stream<Arguments> invalidRequests() {
		UUID eventId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		String valid = eventJson(eventId, callId, "cust-100", "CALL_STARTED", 1, OCCURRED_AT, "{}");
		return Stream.of(
				Arguments.of("missing fields", "{}", "eventId"),
				Arguments.of("blank customer reference",
						eventJson(eventId, callId, " ", "CALL_STARTED", 1, OCCURRED_AT, "{}"),
						"customerReference"),
				Arguments.of("customer reference too long",
						eventJson(eventId, callId, "x".repeat(101), "CALL_STARTED", 1, OCCURRED_AT, "{}"),
						"customerReference"),
				Arguments.of("negative sequence",
						eventJson(eventId, callId, "cust-100", "CALL_STARTED", -1, OCCURRED_AT, "{}"),
						"sequenceNumber"),
				Arguments.of("null payload", valid.replace("{}", "null"), "payload"),
				Arguments.of("unknown event type", valid.replace("CALL_STARTED", "NOT_AN_EVENT"), null),
				Arguments.of("invalid event id", valid.replace(eventId.toString(), "not-a-uuid"), null),
				Arguments.of("malformed json", "{", null),
				Arguments.of("json array", "[]", null));
	}

	private static String eventJson(
			UUID eventId,
			UUID callId,
			String customerReference,
			String eventType,
			long sequenceNumber,
			String occurredAt,
			String payload) {
		return """
				{
				  "eventId": "%s",
				  "callId": "%s",
				  "customerReference": "%s",
				  "eventType": "%s",
				  "sequenceNumber": %d,
				  "occurredAt": "%s",
				  "payload": %s
				}
				""".formatted(eventId, callId, customerReference, eventType, sequenceNumber, occurredAt, payload);
	}

	private record StoredCallEvent(
			UUID eventId,
			UUID callId,
			String customerReference,
			String eventType,
			long sequenceNumber,
			Instant occurredAt,
			String payload,
			Instant receivedAt
	) {
	}

}
