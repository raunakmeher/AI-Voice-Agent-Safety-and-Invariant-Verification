package com.vigilant.messaging;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

@Component
public class DlqPublisher {

	private static final Logger log = LoggerFactory.getLogger(DlqPublisher.class);

	private final KafkaTemplate<String, String> kafkaTemplate;
	private final MessagingProperties properties;
	private final OutboxProperties outboxProperties;
	private final JsonMapper jsonMapper;
	private final MessagingMetrics metrics;

	public DlqPublisher(
			KafkaTemplate<String, String> kafkaTemplate,
			MessagingProperties properties,
			OutboxProperties outboxProperties,
			JsonMapper jsonMapper,
			MessagingMetrics metrics) {
		this.kafkaTemplate = kafkaTemplate;
		this.properties = properties;
		this.outboxProperties = outboxProperties;
		this.jsonMapper = jsonMapper;
		this.metrics = metrics;
	}

	public void publish(DlqMessage message) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("eventId", message.eventId() == null ? null : message.eventId().toString());
		body.put("callId", message.callId() == null ? null : message.callId().toString());
		body.put("eventType", message.eventType());
		body.put("failureCategory", message.failureCategory());
		body.put("attemptCount", message.attemptCount());
		body.put("failedAt", message.failedAt().toString());
		if (message.envelope() != null) {
			body.put("envelope", message.envelope());
		}
		String key = message.callId() == null ? "unkeyed" : message.callId().toString();
		try {
			kafkaTemplate.send(properties.dlqTopic(), key, jsonMapper.writeValueAsString(body))
					.get(outboxProperties.sendTimeoutMs(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while publishing a dead letter");
		}
		catch (ExecutionException | TimeoutException exception) {
			throw new IllegalStateException(exception.getClass().getSimpleName());
		}
		catch (RuntimeException exception) {
			throw new IllegalStateException(exception.getClass().getSimpleName());
		}
		metrics.dlq();
		log.warn("Routed event {} to the dead letter topic as {}", message.eventId(), message.failureCategory());
	}

}
