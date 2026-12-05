package com.vigilant.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaAdmin;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "management.health.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class KafkaHealthConfiguration {

	/**
	 * The registry drops the {@code HealthIndicator} suffix, so this bean is published as {@code kafka}.
	 */
	@Bean
	HealthIndicator kafkaHealthIndicator(KafkaAdmin kafkaAdmin) {
		return new KafkaClusterHealthIndicator(kafkaAdmin);
	}

}
