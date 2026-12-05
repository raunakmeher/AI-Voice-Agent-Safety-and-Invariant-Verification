package com.vigilant.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.DescribeClusterOptions;
import org.apache.kafka.clients.admin.DescribeClusterResult;
import org.apache.kafka.common.KafkaFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaAdmin;

class KafkaClusterHealthIndicatorTest {

	private static final String BROKER = "secret-broker.internal:9092";
	private static final String CREDENTIAL = "secret-password";

	private final ApplicationContextRunner contexts = new ApplicationContextRunner()
			.withUserConfiguration(KafkaHealthConfiguration.class)
			.withBean(KafkaAdmin.class, () -> mock(KafkaAdmin.class));

	@Test
	void reachableClusterIsUpWithoutConnectionDetails() throws Exception {
		Probe probe = probe();
		when(probe.clusterId.get(anyLong(), any(TimeUnit.class))).thenReturn("cluster-1");

		Health health = probe.indicator.health();

		assertThat(health.getStatus()).isEqualTo(Status.UP);
		assertThat(health.getDetails()).isEmpty();
		assertThat(health.toString()).doesNotContain(BROKER, CREDENTIAL, "cluster-1");
		assertThat(probe.captured.get()).containsEntry(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, BROKER);
		assertThat(probe.captured.get()).containsEntry(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 2000);
		assertThat(probe.captured.get()).containsEntry(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 2000);
		assertThat(probe.captured.get()).containsEntry(AdminClientConfig.RETRIES_CONFIG, 0);
		new AdminClientConfig(probe.captured.get());
		ArgumentCaptor<DescribeClusterOptions> options = ArgumentCaptor.forClass(DescribeClusterOptions.class);
		verify(probe.client).describeCluster(options.capture());
		assertThat(options.getValue().timeoutMs()).isEqualTo(2000);
		verify(probe.client).close(KafkaClusterHealthIndicator.CHECK_TIMEOUT);
	}

	@Test
	void unreachableClusterIsDownWithoutExceptionOrBrokerDetails() throws Exception {
		Probe probe = probe();
		when(probe.clusterId.get(anyLong(), any(TimeUnit.class))).thenThrow(new ExecutionException(
				"Connection to " + BROKER + " failed for " + CREDENTIAL,
				new java.io.IOException(BROKER)));

		Health health = probe.indicator.health();

		assertThat(health.getStatus()).isEqualTo(Status.DOWN);
		assertThat(health.getDetails()).isEmpty();
		assertThat(health.toString()).doesNotContain(BROKER, CREDENTIAL, "Exception", "failed");
		verify(probe.client).close(KafkaClusterHealthIndicator.CHECK_TIMEOUT);
	}

	@Test
	void blankClusterIdIsDown() throws Exception {
		Probe probe = probe();
		when(probe.clusterId.get(anyLong(), any(TimeUnit.class))).thenReturn(" ");

		Health health = probe.indicator.health();

		assertThat(health.getStatus()).isEqualTo(Status.DOWN);
		assertThat(health.getDetails()).isEmpty();
	}

	@Test
	void disabledPropertyDoesNotRegisterTheIndicator() {
		contexts.withPropertyValues("management.health.kafka.enabled=false")
				.run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context).doesNotHaveBean(HealthIndicator.class);
					assertThat(context).doesNotHaveBean(KafkaClusterHealthIndicator.class);
				});
	}

	@Test
	void enabledPropertyRegistersTheKafkaIndicator() {
		contexts.withPropertyValues("management.health.kafka.enabled=true")
				.run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context).hasSingleBean(HealthIndicator.class);
					assertThat(context.getBean(HealthIndicator.class)).isInstanceOf(KafkaClusterHealthIndicator.class);
				});
	}

	private static Probe probe() {
		KafkaAdmin kafkaAdmin = mock(KafkaAdmin.class);
		when(kafkaAdmin.getConfigurationProperties()).thenReturn(Map.of(
				AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, BROKER,
				"sasl.jaas.config", "password=\"" + CREDENTIAL + "\""));
		Admin client = mock(Admin.class);
		DescribeClusterResult described = mock(DescribeClusterResult.class);
		@SuppressWarnings("unchecked")
		KafkaFuture<String> clusterId = mock(KafkaFuture.class);
		when(client.describeCluster(any(DescribeClusterOptions.class))).thenReturn(described);
		when(described.clusterId()).thenReturn(clusterId);
		AtomicReference<Map<String, Object>> captured = new AtomicReference<>();
		KafkaClusterHealthIndicator indicator = new KafkaClusterHealthIndicator(kafkaAdmin, config -> {
			captured.set(Map.copyOf(config));
			return client;
		});
		return new Probe(indicator, client, clusterId, captured);
	}

	private record Probe(
			KafkaClusterHealthIndicator indicator,
			Admin client,
			KafkaFuture<String> clusterId,
			AtomicReference<Map<String, Object>> captured) {
	}

}
