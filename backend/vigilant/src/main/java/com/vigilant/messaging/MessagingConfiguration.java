package com.vigilant.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@EnableConfigurationProperties({MessagingProperties.class, OutboxProperties.class})
public class MessagingConfiguration {

	@Bean
	NewTopic vigilantEventsTopic(MessagingProperties properties) {
		return TopicBuilder.name(properties.eventsTopic())
				.partitions(properties.partitions())
				.replicas(1)
				.build();
	}

	@Bean
	NewTopic vigilantEventsDlqTopic(MessagingProperties properties) {
		return TopicBuilder.name(properties.dlqTopic())
				.partitions(properties.partitions())
				.replicas(1)
				.build();
	}

	@Bean
	ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
			ConsumerFactory<String, String> consumerFactory,
			MessagingProperties properties) {
		ConcurrentKafkaListenerContainerFactory<String, String> factory = new ConcurrentKafkaListenerContainerFactory<>();
		factory.setConsumerFactory(consumerFactory);
		factory.setConcurrency(Math.max(1, properties.concurrency()));
		factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL);
		factory.getContainerProperties().setSyncCommits(true);
		return factory;
	}

}
