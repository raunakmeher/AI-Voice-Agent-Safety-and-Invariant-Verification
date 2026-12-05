package com.vigilant.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.vigilant.support.PostgresIntegrationSupport;

class CorsConfigurationTest extends PostgresIntegrationSupport {

	private static final String ALLOWED = "http://localhost:5173";
	private static final String REJECTED = "https://untrusted.example";

	@LocalServerPort
	private int port;

	private RestClient client;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
	}

	@Test
	void approvedOriginReceivesCorsHeadersOnTheApiAndActuator() {
		String callPath = "/api/v1/verifications/calls/" + UUID.randomUUID();
		ResponseEntity<String> missing = exchange(HttpMethod.GET, callPath, ALLOWED, null, null);
		ResponseEntity<String> health = exchange(HttpMethod.GET, "/actuator/health", ALLOWED, null, null);

		assertThat(missing.getStatusCode().value()).isEqualTo(404);
		assertThat(missing.getBody()).contains("Resource not found");
		assertThat(allowOrigin(missing)).isEqualTo(ALLOWED);
		assertThat(missing.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isNull();

		assertThat(health.getStatusCode().value()).isEqualTo(200);
		assertThat(health.getBody()).contains("\"status\":\"UP\"");
		assertThat(allowOrigin(health)).isEqualTo(ALLOWED);
	}

	@Test
	void preflightAdvertisesTheConfiguredMethodsAndHeaders() {
		ResponseEntity<String> api = exchange(
				HttpMethod.OPTIONS,
				"/api/v1/verifications/calls/" + UUID.randomUUID(),
				ALLOWED,
				"GET",
				"Content-Type, Accept, Authorization");
		ResponseEntity<String> actuator = exchange(
				HttpMethod.OPTIONS,
				"/actuator/health",
				ALLOWED,
				"GET",
				"Content-Type, Accept, Authorization");

		assertThat(api.getStatusCode().is2xxSuccessful()).isTrue();
		assertThat(actuator.getStatusCode().is2xxSuccessful()).isTrue();
		for (ResponseEntity<String> response : java.util.List.of(api, actuator)) {
			assertThat(allowOrigin(response)).isEqualTo(ALLOWED);
			String methods = response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS);
			assertThat(methods).contains("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
			String headers = response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS);
			assertThat(headers.toLowerCase()).contains("content-type", "accept", "authorization");
			assertThat(response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isNull();
		}
	}

	@Test
	void unapprovedOriginDoesNotReceiveAnAllowOriginHeader() {
		ResponseEntity<String> read = exchange(
				HttpMethod.GET,
				"/api/v1/verifications/calls/" + UUID.randomUUID(),
				REJECTED,
				null,
				null);
		ResponseEntity<String> preflight = exchange(
				HttpMethod.OPTIONS,
				"/actuator/metrics",
				REJECTED,
				"GET",
				"Accept");

		assertThat(allowOrigin(read)).isNull();
		assertThat(allowOrigin(preflight)).isNull();
		assertThat(preflight.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS)).isNull();
	}

	private ResponseEntity<String> exchange(
			HttpMethod method,
			String path,
			String origin,
			String requestMethod,
			String requestHeaders) {
		try {
			var request = client.method(method)
					.uri(path)
					.header(HttpHeaders.ORIGIN, origin);
			if (requestMethod != null) {
				request = request.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, requestMethod);
			}
			if (requestHeaders != null) {
				request = request.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, requestHeaders);
			}
			return request.retrieve().toEntity(String.class);
		}
		catch (RestClientResponseException exception) {
			return ResponseEntity.status(exception.getStatusCode())
					.headers(exception.getResponseHeaders())
					.body(exception.getResponseBodyAsString());
		}
	}

	private static String allowOrigin(ResponseEntity<String> response) {
		return response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
	}

}
