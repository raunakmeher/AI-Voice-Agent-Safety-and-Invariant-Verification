package com.vigilant.messaging;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.ingestion.persistence.StoredCallEventRow;
import com.vigilant.messaging.EventProcessingRepository.ProcessedEventRow;
import com.vigilant.verification.schedule.VerificationTrigger;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Downstream audit pipeline. It does not authorize tools and does not change call_events.
 * Same-call work waits until every lower stored sequence is complete. A gap is deferred
 * and the Kafka offset can still move, so one call cannot stall other calls on the partition.
 */
@Service
public class EventProcessingService {

	private static final Logger log = LoggerFactory.getLogger(EventProcessingService.class);

	private final EventProcessingRepository processingRepository;
	private final CallEventRepository callEventRepository;
	private final DlqPublisher dlqPublisher;
	private final MessagingProperties properties;
	private final MessagingMetrics metrics;
	private final JsonMapper jsonMapper;
	private final VerificationTrigger verificationTrigger;
	private final TransactionTemplate transactionTemplate;
	private final AtomicReference<Fault> fault = new AtomicReference<>();

	public EventProcessingService(
			PlatformTransactionManager transactionManager,
			EventProcessingRepository processingRepository,
			CallEventRepository callEventRepository,
			DlqPublisher dlqPublisher,
			MessagingProperties properties,
			MessagingMetrics metrics,
			JsonMapper jsonMapper,
			VerificationTrigger verificationTrigger) {
		this.processingRepository = processingRepository;
		this.callEventRepository = callEventRepository;
		this.dlqPublisher = dlqPublisher;
		this.properties = properties;
		this.metrics = metrics;
		this.jsonMapper = jsonMapper;
		this.verificationTrigger = verificationTrigger;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		this.transactionTemplate.setTimeout(10);
	}

	public Delivery handle(String raw) {
		Delivery delivery = processOne(raw);
		afterProgress(delivery);
		return delivery;
	}

	public void retryDeferred() {
		for (String raw : processingRepository.deferredBatch(properties.consumerGroup(), 50)) {
			afterProgress(processOne(raw));
		}
	}

	private void afterProgress(Delivery delivery) {
		if (delivery.callId() == null) {
			return;
		}
		if (delivery.kind() != Delivery.Kind.COMPLETED && delivery.kind() != Delivery.Kind.DUPLICATE) {
			return;
		}
		if (delivery.kind() == Delivery.Kind.COMPLETED) {
			drain(delivery.callId());
		}
		verificationTrigger.onCallProgress(delivery.callId());
	}

	void failNext(UUID eventId, RuntimeException exception) {
		fault.set(new Fault(eventId, exception, false));
	}

	void failAlways(UUID eventId, RuntimeException exception) {
		fault.set(new Fault(eventId, exception, true));
	}

	void clearFault() {
		fault.set(null);
	}

	private Delivery processOne(String raw) {
		long started = System.nanoTime();
		EventEnvelope envelope;
		try {
			envelope = EventEnvelope.parse(raw, jsonMapper);
		}
		catch (PermanentEventException exception) {
			publishDlq(null, exception.category(), 1, raw);
			return Delivery.dlq(null, exception.category(), 1);
		}
		try {
			Delivery delivery = require(transactionTemplate.execute(status -> doHandle(envelope, raw)));
			if (delivery.kind() == Delivery.Kind.COMPLETED) {
				metrics.latency().record(Duration.ofNanos(System.nanoTime() - started));
			}
			if (delivery.kind() == Delivery.Kind.DLQ) {
				publishDlq(envelope, delivery.category(), delivery.attempts(), raw);
				processingRepository.markExhausted(properties.consumerGroup(), envelope.eventId());
			}
			return delivery;
		}
		catch (PermanentEventException exception) {
			publishDlq(envelope, exception.category(), 1, raw);
			return Delivery.dlq(envelope.callId(), exception.category(), 1);
		}
		catch (DataAccessException exception) {
			int attempts = require(transactionTemplate.execute(status -> processingRepository.recordFailure(
					properties.consumerGroup(), envelope, raw, exception.getClass().getSimpleName())));
			metrics.failed();
			log.warn("Processing failed for event {} on attempt {}", envelope.eventId(), attempts);
			if (attempts >= properties.maxAttempts()) {
				publishDlq(envelope, "TRANSIENT_FAILURE", attempts, raw);
				processingRepository.markExhausted(properties.consumerGroup(), envelope.eventId());
				return Delivery.dlq(envelope.callId(), "TRANSIENT_FAILURE", attempts);
			}
			return new Delivery(Delivery.Kind.RETRY, envelope.callId(), "TRANSIENT_FAILURE", attempts);
		}
	}

	private Delivery doHandle(EventEnvelope envelope, String raw) {
		String consumer = properties.consumerGroup();
		Optional<ProcessedEventRow> existing = processingRepository.lock(consumer, envelope.eventId());
		if (existing.isPresent() && isTerminal(existing.get().status())) {
			processingRepository.log(consumer, envelope.eventId(), envelope.callId(), "DUPLICATE");
			metrics.duplicate();
			log.info("Duplicate delivery of event {}", envelope.eventId());
			return Delivery.of(Delivery.Kind.DUPLICATE, envelope.callId());
		}
		StoredCallEventRow stored = storedOrReject(envelope);
		rejectMismatch(envelope, stored);
		String deferral = blockedBy(envelope);
		int attempts = existing.map(ProcessedEventRow::attemptCount).orElse(0);
		int deferrals = existing.map(ProcessedEventRow::deferralCount).orElse(0);
		if (deferral != null) {
			deferrals++;
			if (deferrals >= properties.maxDeferrals()) {
				processingRepository.save(consumer, envelope, raw, "FAILED", attempts, deferrals, deferral);
				processingRepository.log(consumer, envelope.eventId(), envelope.callId(), "FAILED");
				return Delivery.dlq(envelope.callId(), "SEQUENCE_GAP", deferrals);
			}
			processingRepository.save(consumer, envelope, raw, "DEFERRED", attempts, deferrals, deferral);
			processingRepository.log(consumer, envelope.eventId(), envelope.callId(), "DEFERRED");
			log.info("Deferred event {} because {}", envelope.eventId(), deferral);
			return new Delivery(Delivery.Kind.DEFERRED, envelope.callId(), deferral, deferrals);
		}
		processingRepository.ensurePlaceholder(consumer, envelope, raw);
		existing = processingRepository.lock(consumer, envelope.eventId());
		if (existing.isPresent() && isTerminal(existing.get().status())) {
			processingRepository.log(consumer, envelope.eventId(), envelope.callId(), "DUPLICATE");
			metrics.duplicate();
			return Delivery.of(Delivery.Kind.DUPLICATE, envelope.callId());
		}
		checkFault(envelope.eventId());
		processingRepository.log(consumer, envelope.eventId(), envelope.callId(), "RECEIVED");
		processingRepository.log(consumer, envelope.eventId(), envelope.callId(), "STARTED");
		int nextAttempt = attempts + 1;
		processingRepository.save(consumer, envelope, raw, "COMPLETED", nextAttempt, deferrals, null);
		processingRepository.log(consumer, envelope.eventId(), envelope.callId(), "COMPLETED");
		metrics.processed();
		log.info("Processed event {} for call {}", envelope.eventId(), envelope.callId());
		return Delivery.of(Delivery.Kind.COMPLETED, envelope.callId());
	}

	private StoredCallEventRow storedOrReject(EventEnvelope envelope) {
		Optional<StoredCallEventRow> stored = callEventRepository.findStoredByEventId(envelope.eventId());
		if (stored.isPresent()) {
			return stored.get();
		}
		if (callEventRepository.eventIdForSequence(envelope.callId(), envelope.sequenceNumber()).isPresent()) {
			throw new PermanentEventException("DUPLICATE_SEQUENCE");
		}
		throw new PermanentEventException("NOT_IN_LOG");
	}

	private void rejectMismatch(EventEnvelope envelope, StoredCallEventRow stored) {
		JsonNode storedPayload = jsonMapper.readTree(stored.payloadJson());
		JsonNode incomingPayload = jsonMapper.readTree(jsonMapper.writeValueAsString(envelope.payload()));
		if (!stored.eventId().equals(envelope.eventId())
				|| !stored.callId().equals(envelope.callId())
				|| stored.eventType() != envelope.eventType()
				|| stored.sequenceNumber() != envelope.sequenceNumber()
				|| stored.admission() != envelope.admission()
				|| !sameInstant(stored.occurredAt(), envelope.occurredAt())
				|| !sameInstant(stored.receivedAt(), envelope.receivedAt())
				|| !storedPayload.equals(incomingPayload)) {
			throw new PermanentEventException("ENVELOPE_MISMATCH");
		}
	}

	private String blockedBy(EventEnvelope envelope) {
		List<Long> lower = callEventRepository.sequenceNumbersBefore(envelope.callId(), envelope.sequenceNumber());
		long expected = -1;
		for (Long sequence : lower) {
			if (expected >= 0 && sequence != expected) {
				return "SEQUENCE_GAP";
			}
			UUID predecessor = callEventRepository.eventIdForSequence(envelope.callId(), sequence)
					.orElseThrow(() -> new PermanentEventException("NOT_IN_LOG"));
			if (!processingRepository.isCompleted(properties.consumerGroup(), predecessor)) {
				return "SEQUENCE_NOT_READY";
			}
			expected = sequence + 1;
		}
		if (!lower.isEmpty() && expected != envelope.sequenceNumber()) {
			return "SEQUENCE_GAP";
		}
		return null;
	}

	private void drain(UUID callId) {
		for (int guard = 0; guard < 100; guard++) {
			boolean progressed = false;
			for (String raw : processingRepository.deferredForCall(properties.consumerGroup(), callId)) {
				Delivery delivery = processOne(raw);
				if (delivery.kind() == Delivery.Kind.COMPLETED) {
					progressed = true;
				}
			}
			if (!progressed) {
				return;
			}
		}
	}

	private void publishDlq(EventEnvelope envelope, String category, int attempts, String raw) {
		JsonNode body = null;
		if (raw != null && raw.length() <= 4000) {
			try {
				JsonNode parsed = jsonMapper.readTree(raw);
				if (parsed != null && parsed.isObject()) {
					body = parsed;
				}
			}
			catch (RuntimeException ignored) {
				body = null;
			}
		}
		UUID eventId = envelope == null ? null : envelope.eventId();
		UUID callId = envelope == null ? null : envelope.callId();
		String eventType = envelope == null ? null : envelope.eventType().name();
		dlqPublisher.publish(new DlqMessage(eventId, callId, eventType, category, attempts, Instant.now(), body));
	}

	private void checkFault(UUID eventId) {
		Fault pending = fault.get();
		if (pending == null || !pending.eventId().equals(eventId)) {
			return;
		}
		if (!pending.always()) {
			fault.compareAndSet(pending, null);
		}
		throw pending.exception();
	}

	private static boolean isTerminal(String status) {
		return "COMPLETED".equals(status);
	}

	private static boolean sameInstant(Instant left, Instant right) {
		return left.truncatedTo(ChronoUnit.MICROS).equals(right.truncatedTo(ChronoUnit.MICROS));
	}

	private static <T> T require(T value) {
		if (value == null) {
			throw new IllegalStateException("Processing transaction returned no result");
		}
		return value;
	}

	private record Fault(UUID eventId, RuntimeException exception, boolean always) {
	}

}
