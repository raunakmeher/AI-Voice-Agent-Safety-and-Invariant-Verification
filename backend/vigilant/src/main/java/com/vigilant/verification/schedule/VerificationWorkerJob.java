package com.vigilant.verification.schedule;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "vigilant.verification.worker-enabled", havingValue = "true")
public class VerificationWorkerJob {

	private final VerificationWorker worker;

	public VerificationWorkerJob(VerificationWorker worker) {
		this.worker = worker;
	}

	@Scheduled(fixedDelayString = "${vigilant.verification.poll-interval-ms:1000}")
	public void poll() {
		worker.runOnce();
	}

}
