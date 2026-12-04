package com.vigilant.messaging;

import java.time.Duration;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Consumes audit events. Offset commits happen only after the database transaction commits.
 * A retry pauses this partition briefly; a sequence gap does not, because the event is deferred
 * and acknowledged.
 */
@Component
public class EventProcessingConsumer {

	private final EventProcessingService eventProcessingService;
	private final MessagingProperties properties;

	public EventProcessingConsumer(EventProcessingService eventProcessingService, MessagingProperties properties) {
		this.eventProcessingService = eventProcessingService;
		this.properties = properties;
	}

	@KafkaListener(
			topics = "${vigilant.messaging.events-topic:vigilant.events}",
			groupId = "${vigilant.messaging.consumer-group:vigilant.event-processor}")
	public void onEvent(String payload, Acknowledgment acknowledgment) {
		Delivery delivery = eventProcessingService.handle(payload);
		if (delivery.kind() == Delivery.Kind.RETRY) {
			acknowledgment.nack(Duration.ofMillis(properties.retryDelayMs()));
			return;
		}
		acknowledgment.acknowledge();
	}

}
