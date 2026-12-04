package com.vigilant.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "vigilant.outbox.publisher-enabled", havingValue = "true")
public class OutboxPublishJob {

	private final OutboxPublisher outboxPublisher;

	public OutboxPublishJob(OutboxPublisher outboxPublisher) {
		this.outboxPublisher = outboxPublisher;
	}

	@Scheduled(fixedDelayString = "${vigilant.outbox.poll-interval-ms:1000}")
	public void publish() {
		outboxPublisher.publishPending();
	}

}
