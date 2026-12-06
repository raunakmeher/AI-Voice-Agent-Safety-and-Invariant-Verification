package com.vigilant.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
		"spring.kafka.bootstrap-servers=127.0.0.1:1",
		"spring.kafka.admin.auto-create=false",
		"spring.kafka.listener.auto-startup=false",
		"spring.kafka.listener.missing-topics-fatal=false",
		"management.health.kafka.enabled=false",
		"logging.level.org.apache.kafka=error",
		"logging.level.kafka=error",
		"management.endpoints.web.exposure.include=health,info,metrics",
		"management.endpoint.health.access=read-only",
		"management.endpoint.info.access=read-only",
		"management.endpoint.metrics.access=read-only",
		"vigilant.outbox.publisher-enabled=false",
		"vigilant.processing.retry-enabled=false",
		"vigilant.verification.worker-enabled=false",
		"vigilant.transcription.worker-enabled=false"
})
public abstract class PostgresIntegrationSupport {

	@DynamicPropertySource
	static void configureDatabase(DynamicPropertyRegistry registry) {
		EphemeralPostgres.register(registry);
	}

}
