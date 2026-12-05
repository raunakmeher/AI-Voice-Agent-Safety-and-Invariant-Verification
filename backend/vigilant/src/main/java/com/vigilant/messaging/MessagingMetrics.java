package com.vigilant.messaging;

import org.springframework.stereotype.Component;

import com.vigilant.ingestion.outbox.OutboxRepository;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

@Component
public class MessagingMetrics {

	private final Counter published;
	private final Counter publishFailures;
	private final Counter processed;
	private final Counter duplicates;
	private final Counter failures;
	private final Counter dlq;
	private final Timer latency;

	public MessagingMetrics(MeterRegistry registry, OutboxRepository outboxRepository, EventProcessingRepository processingRepository) {
		this.published = Counter.builder("vigilant.outbox.published").register(registry);
		this.publishFailures = Counter.builder("vigilant.outbox.publish.failures").register(registry);
		this.processed = Counter.builder("vigilant.consumer.processed").register(registry);
		this.duplicates = Counter.builder("vigilant.consumer.duplicates").register(registry);
		this.failures = Counter.builder("vigilant.consumer.failures").register(registry);
		this.dlq = Counter.builder("vigilant.consumer.dlq").register(registry);
		this.latency = Timer.builder("vigilant.consumer.latency").register(registry);
		io.micrometer.core.instrument.Gauge.builder("vigilant.outbox.unpublished", outboxRepository, OutboxRepository::countUnpublished)
				.register(registry);
		io.micrometer.core.instrument.Gauge.builder("vigilant.consumer.deferred", processingRepository, repository -> repository.countStatus("DEFERRED"))
				.register(registry);
	}

	public void published() {
		published.increment();
	}

	public void publishFailed() {
		publishFailures.increment();
	}

	public void processed() {
		processed.increment();
	}

	public void duplicate() {
		duplicates.increment();
	}

	public void failed() {
		failures.increment();
	}

	public void dlq() {
		dlq.increment();
	}

	public Timer latency() {
		return latency;
	}

}
