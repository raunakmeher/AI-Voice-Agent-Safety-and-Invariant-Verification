package com.vigilant.web;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/**
 * Browser access for the inspection dashboard. One origin, no credentials.
 * A servlet filter covers API and Actuator responses, including error responses.
 */
@Configuration
@EnableConfigurationProperties(CorsSettings.class)
public class WebCorsConfiguration {

	static final List<String> METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
	static final List<String> HEADERS = List.of("Content-Type", "Accept", "Authorization");

	@Bean
	public CorsFilter corsFilter(CorsSettings settings) {
		CorsConfiguration configuration = new CorsConfiguration();
		configuration.setAllowedOrigins(List.of(settings.getAllowedOrigin()));
		configuration.setAllowedMethods(METHODS);
		configuration.setAllowedHeaders(HEADERS);
		configuration.setAllowCredentials(false);
		configuration.setMaxAge(Duration.ofSeconds(1800));
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/api/**", configuration);
		source.registerCorsConfiguration("/actuator/**", configuration);
		return new CorsFilter(source);
	}

}
