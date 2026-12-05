package com.vigilant.messaging;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.DescribeClusterOptions;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Cluster reachability for Actuator. Uses a short-lived admin client built from
 * {@link KafkaAdmin} configuration. {@code KafkaAdmin.clusterId()} is not used:
 * it caches the first result and waits for the admin operation timeout.
 */
final class KafkaClusterHealthIndicator implements HealthIndicator {

	static final Duration CHECK_TIMEOUT = Duration.ofSeconds(2);

	private final KafkaAdmin kafkaAdmin;
	private final AdminFactory clients;

	KafkaClusterHealthIndicator(KafkaAdmin kafkaAdmin) {
		this(kafkaAdmin, config -> AdminClient.create(config));
	}

	KafkaClusterHealthIndicator(KafkaAdmin kafkaAdmin, AdminFactory clients) {
		this.kafkaAdmin = kafkaAdmin;
		this.clients = clients;
	}

	@Override
	public Health health() {
		Admin admin = null;
		try {
			Map<String, Object> config = boundedConfig(kafkaAdmin.getConfigurationProperties());
			admin = clients.create(config);
			int timeoutMs = Math.toIntExact(CHECK_TIMEOUT.toMillis());
			String clusterId = admin.describeCluster(new DescribeClusterOptions().timeoutMs(timeoutMs))
					.clusterId()
					.get(CHECK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
			if (clusterId == null || clusterId.isBlank()) {
				return Health.down().build();
			}
			return Health.up().build();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return Health.down().build();
		}
		catch (Exception ex) {
			return Health.down().build();
		}
		finally {
			if (admin != null) {
				try {
					admin.close(CHECK_TIMEOUT);
				}
				catch (RuntimeException ignored) {
					// Closing must not attach connection details to the health document.
				}
			}
		}
	}

	private static Map<String, Object> boundedConfig(Map<String, Object> source) {
		Map<String, Object> config = new HashMap<>(source);
		int timeoutMs = Math.toIntExact(CHECK_TIMEOUT.toMillis());
		config.put(AdminClientConfig.CLIENT_ID_CONFIG, "vigilant-kafka-health");
		config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, timeoutMs);
		config.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, timeoutMs);
		config.put(AdminClientConfig.RETRIES_CONFIG, 0);
		config.put(AdminClientConfig.SOCKET_CONNECTION_SETUP_TIMEOUT_MS_CONFIG, (long) timeoutMs);
		config.put(AdminClientConfig.SOCKET_CONNECTION_SETUP_TIMEOUT_MAX_MS_CONFIG, (long) timeoutMs);
		config.put(AdminClientConfig.BOOTSTRAP_RESOLVE_TIMEOUT_MS_CONFIG, (long) timeoutMs);
		return config;
	}

	@FunctionalInterface
	interface AdminFactory {

		Admin create(Map<String, Object> config);

	}

}
