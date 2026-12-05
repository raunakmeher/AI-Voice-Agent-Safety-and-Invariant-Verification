package com.vigilant.verification.api;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.vigilant.verification.api.VerificationResponses.VerificationHistoryResponse;
import com.vigilant.verification.api.VerificationResponses.VerificationResultResponse;
import com.vigilant.verification.api.VerificationResponses.VerificationRunResponse;
import com.vigilant.verification.model.TriggerSource;
import com.vigilant.verification.orchestration.VerificationOrchestrator;
import com.vigilant.verification.persistence.StoredVerificationResult;
import com.vigilant.verification.persistence.StoredVerificationRun;
import com.vigilant.verification.persistence.VerificationRepository;

@RestController
@RequestMapping("/api/v1/verifications")
public class VerificationController {

	private final VerificationOrchestrator orchestrator;
	private final VerificationRepository repository;

	public VerificationController(VerificationOrchestrator orchestrator, VerificationRepository repository) {
		this.orchestrator = orchestrator;
		this.repository = repository;
	}

	@PostMapping("/calls/{callId}/run")
	public ResponseEntity<VerificationRunResponse> run(@PathVariable UUID callId) {
		StoredVerificationRun run = orchestrator.verify(callId, TriggerSource.EXPLICIT, null);
		return ResponseEntity.status(HttpStatus.CREATED).body(detail(run));
	}

	@GetMapping("/calls/{callId}")
	public VerificationRunResponse latest(@PathVariable UUID callId) {
		return detail(repository.latest(callId).orElseThrow(VerificationNotFoundException::new));
	}

	@GetMapping("/calls/{callId}/history")
	public VerificationHistoryResponse history(
			@PathVariable UUID callId,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		if (page < 0 || size < 1 || size > 100) {
			throw new VerificationRequestException("page must be zero or greater and size must be from 1 to 100");
		}
		List<VerificationRunResponse> runs = repository.history(callId, size, page * size).stream()
				.map(this::detail)
				.toList();
		return new VerificationHistoryResponse(callId, page, size, repository.countRuns(callId), runs);
	}

	@GetMapping("/runs/{runId}")
	public VerificationRunResponse runById(@PathVariable UUID runId) {
		return detail(repository.findRun(runId).orElseThrow(VerificationNotFoundException::new));
	}

	private VerificationRunResponse detail(StoredVerificationRun run) {
		List<VerificationResultResponse> results = repository.results(run.runId()).stream()
				.map(VerificationController::result)
				.toList();
		return new VerificationRunResponse(
				run.runId(),
				run.callId(),
				run.runStatus(),
				run.auditStatus(),
				run.startedAt(),
				run.completedAt(),
				run.policyVersion(),
				run.verifiersExecuted(),
				run.passCount(),
				run.failCount(),
				run.warnCount(),
				run.inconclusiveCount(),
				run.sequenceWatermark(),
				run.timelineComplete(),
				run.triggerSource(),
				run.decisionDrivers(),
				results);
	}

	private static VerificationResultResponse result(StoredVerificationResult result) {
		return new VerificationResultResponse(
				result.verificationId(),
				result.runId(),
				result.callId(),
				result.verifierName(),
				result.category(),
				result.status(),
				result.severity(),
				result.reasonCode(),
				result.description(),
				result.evidenceEventIds(),
				result.metadata(),
				result.evaluatedAt());
	}

}
