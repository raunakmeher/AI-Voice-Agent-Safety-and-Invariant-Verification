package com.vigilant.safety;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.vigilant.consent.ToolConsentPolicy;

@Configuration
public class SafetyGateConfiguration {

	@Bean
	public ToolConsentPolicy toolConsentPolicy() {
		return ToolConsentPolicy.illustrative();
	}

}
