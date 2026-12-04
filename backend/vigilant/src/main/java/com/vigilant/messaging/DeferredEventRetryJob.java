package com.vigilant.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "vigilant.processing.retry-enabled", havingValue = "true")
public class DeferredEventRetryJob {

	private final EventProcessingService eventProcessingService;

	public DeferredEventRetryJob(EventProcessingService eventProcessingService) {
		this.eventProcessingService = eventProcessingService;
	}

	@Scheduled(fixedDelayString = "${vigilant.processing.retry-interval-ms:1000}")
	public void retry() {
		eventProcessingService.retryDeferred();
	}

}
