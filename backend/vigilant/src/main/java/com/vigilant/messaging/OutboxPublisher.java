package com.vigilant.messaging;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.vigilant.ingestion.outbox.OutboxRepository;
import com.vigilant.ingestion.outbox.OutboxRepository.ClaimedOutbox;

/**
 * Publishes claimed outbox rows after the claim transaction has committed.
 * Kafka acknowledgement is at-least-once: a crash before markPublished can
 * publish the same row again, and consumers must ignore that duplicate.
 */
@Component
public class OutboxPublisher {

	private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

	private final OutboxRepository outboxRepository;
	private final OutboxMessageSender sender;
	private final OutboxProperties properties;
	private final MessagingMetrics metrics;

	public OutboxPublisher(
			OutboxRepository outboxRepository,
			OutboxMessageSender sender,
			OutboxProperties properties,
			MessagingMetrics metrics) {
		this.outboxRepository = outboxRepository;
		this.sender = sender;
		this.properties = properties;
		this.metrics = metrics;
	}

	public void publishPending() {
		Instant staleBefore = Instant.now().minusMillis(properties.claimLeaseMs());
		for (ClaimedOutbox claimed : outboxRepository.claim(properties.batchSize(), staleBefore)) {
			deliver(claimed);
		}
	}

	public void deliver(ClaimedOutbox claimed) {
		try {
			sender.send(claimed.callId(), claimed.envelopeJson());
			outboxRepository.markPublished(claimed.outboxId());
			metrics.published();
			log.info("Published event {}", claimed.eventId());
		}
		catch (RuntimeException exception) {
			outboxRepository.markFailed(claimed.outboxId(), exception.getClass().getSimpleName());
			metrics.publishFailed();
			log.warn("Outbox publish failed for event {}: {}", claimed.eventId(), exception.getClass().getSimpleName());
		}
	}

}
