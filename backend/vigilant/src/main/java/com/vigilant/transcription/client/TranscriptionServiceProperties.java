package com.vigilant.transcription.client;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vigilant.transcription.service")
public class TranscriptionServiceProperties {

	private URI baseUrl = URI.create("http://127.0.0.1:8001");
	private Duration timeout = Duration.ofSeconds(60);

	public URI getBaseUrl() {
		return baseUrl;
	}

	public void setBaseUrl(URI baseUrl) {
		this.baseUrl = baseUrl;
	}

	public Duration getTimeout() {
		return timeout;
	}

	public void setTimeout(Duration timeout) {
		this.timeout = timeout;
	}

	public void validate() {
		if (baseUrl == null || !"http".equalsIgnoreCase(baseUrl.getScheme()) || baseUrl.getHost() == null) {
			throw new IllegalArgumentException("Transcription service base URL must be an HTTP URL");
		}
		if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(5)) > 0) {
			throw new IllegalArgumentException("Transcription service timeout must be between 0 and 5 minutes");
		}
	}
}
