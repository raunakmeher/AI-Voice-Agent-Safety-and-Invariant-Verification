package com.vigilant.verification.orchestration;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.vigilant.verification.aggregation.DecisionAggregationEngine;
import com.vigilant.verification.model.AuditOutcome;
import com.vigilant.verification.model.TriggerSource;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.persistence.StoredVerificationRun;
import com.vigilant.verification.persistence.VerificationRepository;
import com.vigilant.verification.verifiers.Verifier;
import com.vigilant.verification.verifiers.VerifierRunner;

@Service
public class VerificationOrchestrator {

	private final VerificationContextLoader loader;
	private final List<Verifier> verifiers;
	private final DecisionAggregationEngine aggregation;
	private final VerificationRepository repository;
	private final TransactionTemplate transactionTemplate;

	public VerificationOrchestrator(
			PlatformTransactionManager transactionManager,
			VerificationContextLoader loader,
			List<Verifier> verifiers,
			DecisionAggregationEngine aggregation,
			VerificationRepository repository) {
		this.loader = loader;
		this.verifiers = List.copyOf(verifiers);
		this.aggregation = aggregation;
		this.repository = repository;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		this.transactionTemplate.setTimeout(10);
	}

	public StoredVerificationRun verify(UUID callId, TriggerSource trigger, Long automaticWatermark) {
		try {
			StoredVerificationRun run = transactionTemplate.execute(status -> doVerify(callId, trigger, automaticWatermark));
			if (run == null) {
				throw new IllegalStateException("Verification transaction returned no run");
			}
			return run;
		}
		catch (DataIntegrityViolationException exception) {
			if (trigger == TriggerSource.AUTOMATIC && automaticWatermark != null && automaticConflict(exception)) {
				return repository.findAutomatic(callId, automaticWatermark).orElseThrow(() -> exception);
			}
			throw exception;
		}
	}

	private StoredVerificationRun doVerify(UUID callId, TriggerSource trigger, Long automaticWatermark) {
		if (trigger == TriggerSource.AUTOMATIC && automaticWatermark != null) {
			var existing = repository.findAutomatic(callId, automaticWatermark);
			if (existing.isPresent()) {
				return existing.get();
			}
		}
		VerificationContext context = loader.load(callId);
		List<VerificationFinding> findings = VerifierRunner.run(verifiers, context);
		int executed = (int) verifiers.stream().filter(verifier -> verifier.applicable(context)).count();
		AuditOutcome outcome = aggregation.aggregate(findings, context.timelineComplete());
		long watermark = trigger == TriggerSource.AUTOMATIC && automaticWatermark != null
				? automaticWatermark
				: context.sequenceWatermark();
		return repository.insert(
				UUID.randomUUID(),
				callId,
				outcome.status(),
				context.policyVersion(),
				executed,
				watermark,
				context.timelineComplete(),
				trigger,
				outcome.drivers(),
				findings,
				Instant.now());
	}

	private static boolean automaticConflict(DataIntegrityViolationException exception) {
		String message = exception.getMostSpecificCause().getMessage();
		return message != null && message.contains("uq_verification_runs_automatic");
	}

}
