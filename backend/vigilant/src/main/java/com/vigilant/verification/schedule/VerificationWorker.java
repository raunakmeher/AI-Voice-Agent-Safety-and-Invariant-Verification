package com.vigilant.verification.schedule;

import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.vigilant.verification.model.TriggerSource;
import com.vigilant.verification.orchestration.VerificationOrchestrator;
import com.vigilant.verification.persistence.StoredVerificationRun;
import com.vigilant.verification.persistence.VerificationJob;
import com.vigilant.verification.persistence.VerificationJobRepository;

@Service
public class VerificationWorker {

	private static final Logger log = LoggerFactory.getLogger(VerificationWorker.class);

	private final VerificationJobRepository jobs;
	private final VerificationOrchestrator orchestrator;
	private final VerificationProperties properties;

	public VerificationWorker(
			VerificationJobRepository jobs,
			VerificationOrchestrator orchestrator,
			VerificationProperties properties) {
		this.jobs = jobs;
		this.orchestrator = orchestrator;
		this.properties = properties;
	}

	public int runOnce() {
		List<VerificationJob> claimed = jobs.claim(
				properties.batchSize(),
				Instant.now().minusMillis(properties.claimLeaseMs()));
		int completed = 0;
		for (VerificationJob job : claimed) {
			try {
				StoredVerificationRun run = orchestrator.verify(job.callId(), TriggerSource.AUTOMATIC, job.sequenceWatermark());
				jobs.complete(job.jobId(), run.runId());
				completed++;
			}
			catch (RuntimeException exception) {
				log.warn("Verification job {} failed with {}", job.jobId(), exception.getClass().getSimpleName());
				jobs.fail(job.jobId(), exception.getClass().getSimpleName());
			}
		}
		return completed;
	}

}
