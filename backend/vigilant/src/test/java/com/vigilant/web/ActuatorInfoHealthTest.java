package com.vigilant.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

import com.vigilant.support.PostgresIntegrationSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ActuatorInfoHealthTest extends PostgresIntegrationSupport {

	@LocalServerPort
	private int port;

	@Autowired
	private JsonMapper jsonMapper;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
	}

	@Test
	void mainConfigurationPublishesNameAndVersionOnly() throws IOException {
		String main = mainApplicationProperties();
		assertThat(main).contains("management.info.env.enabled=true");
		assertThat(main).contains("info.app.name=${spring.application.name}");
		assertThat(main).contains("info.app.version=0.0.1-SNAPSHOT");
		assertThat(main).doesNotContain("@project.version@");
		assertThat(main).doesNotContain("management.info.java.enabled=true");
		assertThat(main).doesNotContain("management.info.os.enabled=true");
		assertThat(main).doesNotContain("management.info.git.enabled=true");

		JsonNode info = jsonMapper.readTree(client.get().uri("/actuator/info").retrieve().body(String.class));
		assertThat(info.size()).isEqualTo(1);
		assertThat(info.path("app").path("name").asString()).isEqualTo("vigilant");
		assertThat(info.path("app").path("version").asString()).isEqualTo("0.0.1-SNAPSHOT");
		assertThat(info.path("app").size()).isEqualTo(2);
		assertThat(info.has("java")).isFalse();
		assertThat(info.has("os")).isFalse();
		assertThat(info.has("process")).isFalse();
		assertThat(info.has("ssl")).isFalse();
		assertThat(info.has("git")).isFalse();
		assertThat(info.toString()).doesNotContain("password", "9092", "jdbc:");
	}

	@Test
	void databaseHealthStaysUpWhileKafkaHealthIsDisabled() {
		String body = client.get()
				.uri("/actuator/health")
				.header(HttpHeaders.ACCEPT, "application/vnd.spring-boot.actuator.v3+json")
				.retrieve()
				.body(String.class);
		JsonNode health = jsonMapper.readTree(body);

		assertThat(health.path("status").asString()).isEqualTo("UP");
		assertThat(health.path("components").path("db").path("status").asString()).isEqualTo("UP");
		assertThat(health.path("components").has("kafka")).isFalse();
		assertThat(body).doesNotContain("127.0.0.1:1", "localhost:9092", "Exception");
	}

	private static String mainApplicationProperties() throws IOException {
		ArrayList<URL> resources = Collections.list(
				ActuatorInfoHealthTest.class.getClassLoader().getResources("application.properties"));
		for (URL resource : resources) {
			String text = new String(resource.openStream().readAllBytes(), StandardCharsets.UTF_8);
			if (text.contains("spring.application.name=vigilant")) {
				return text;
			}
		}
		throw new AssertionError("Main application.properties was not on the classpath");
	}

}
