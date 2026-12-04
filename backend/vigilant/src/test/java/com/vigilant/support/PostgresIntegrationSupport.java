package com.vigilant.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class PostgresIntegrationSupport {

	@DynamicPropertySource
	static void configureDatabase(DynamicPropertyRegistry registry) {
		EphemeralPostgres.register(registry);
	}

}
