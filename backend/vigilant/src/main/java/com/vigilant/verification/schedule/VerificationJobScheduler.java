package com.vigilant.verification.schedule;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.vigilant.messaging.EventProcessingRepository;
import com.vigilant.messaging.MessagingProperties;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.orchestration.VerificationContextLoader;
import com.vigilant.verification.persistence.VerificationJobRepository;

@Component
public class VerificationJobScheduler implements VerificationTrigger {

	private final VerificationContextLoader loader;
	private final EventProcessingRepository processingRepository;
	private final MessagingProperties messagingProperties;
	private final VerificationJobRepository jobs;

	public VerificationJobScheduler(
			VerificationContextLoader loader,
			EventProcessingRepository processingRepository,
			MessagingProperties messagingProperties,
			VerificationJobRepository jobs) {
		this.loader = loader;
		this.processingRepository = processingRepository;
		this.messagingProperties = messagingProperties;
		this.jobs = jobs;
	}

	@Override
	public void onCallProgress(UUID callId) {
		VerificationContext context = loader.load(callId);
		if (!context.timelineComplete()) {
			return;
		}
		String consumer = messagingProperties.consumerGroup();
		long deferred = processingRepository.countWithStatus(consumer, callId, "DEFERRED");
		long completed = processingRepository.countWithStatus(consumer, callId, "COMPLETED");
		if (deferred > 0 || completed < context.timeline().size()) {
			return;
		}
		jobs.enqueue(callId, context.sequenceWatermark());
	}

}
