package com.vigilant.messaging;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class KafkaOutboxSender implements OutboxMessageSender {

	private final KafkaTemplate<String, String> kafkaTemplate;
	private final MessagingProperties messagingProperties;
	private final OutboxProperties outboxProperties;

	public KafkaOutboxSender(
			KafkaTemplate<String, String> kafkaTemplate,
			MessagingProperties messagingProperties,
			OutboxProperties outboxProperties) {
		this.kafkaTemplate = kafkaTemplate;
		this.messagingProperties = messagingProperties;
		this.outboxProperties = outboxProperties;
	}

	@Override
	public void send(UUID callId, String envelopeJson) {
		try {
			kafkaTemplate.send(messagingProperties.eventsTopic(), callId.toString(), envelopeJson)
					.get(outboxProperties.sendTimeoutMs(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while publishing");
		}
		catch (ExecutionException | TimeoutException exception) {
			throw new IllegalStateException(exception.getClass().getSimpleName());
		}
	}

}
