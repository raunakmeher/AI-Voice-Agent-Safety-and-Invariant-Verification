package com.vigilant.transcription.client;

import java.net.http.HttpClient;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(TranscriptionServiceProperties.class)
public class TranscriptionClientConfiguration {

	@Bean
	RestClient transcriptionRestClient(TranscriptionServiceProperties properties) {
		properties.validate();
		HttpClient httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(properties.getTimeout())
				.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(properties.getTimeout());
		return RestClient.builder()
				.baseUrl(properties.getBaseUrl().toString())
				.requestFactory(requestFactory)
				.build();
	}
}
