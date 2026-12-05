package com.vigilant.execution;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.vigilant.consent.EnforcementConsent;
import com.vigilant.consent.ToolConsentPolicy;
import com.vigilant.execution.api.ExecuteToolRequest;
import com.vigilant.execution.persistence.ExecutionClaim;
import com.vigilant.execution.persistence.ExecutionInsert;
import com.vigilant.execution.persistence.StoredExecution;
import com.vigilant.execution.persistence.ToolExecutionRepository;
import com.vigilant.execution.tool.AccountReferenceArguments;
import com.vigilant.execution.tool.ToolArgumentGuard;
import com.vigilant.execution.tool.ToolExecutionResult;
import com.vigilant.execution.tool.ToolExecutor;
import com.vigilant.execution.tool.ToolRegistry;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.ingestion.service.EventConflictException;
import com.vigilant.ingestion.trusted.TrustedToolExecution;
import com.vigilant.ingestion.trusted.TrustedToolExecution.Status;
import com.vigilant.ingestion.trusted.TrustedToolExecutionWriter;

import tools.jackson.databind.json.JsonMapper;

/**
 * Enforces trusted consent and runs a registered local executor.
 * Simulated {@code SafetyGateService} decisions are not an authorization source.
 * The executor is called only after an {@code EXECUTING} row is committed, so a
 * concurrent duplicate sees that row and does not call the executor again.
 */
@Service
public class ExecutionGateway {

	private static final Logger log = LoggerFactory.getLogger(ExecutionGateway.class);

	private final ToolExecutionRepository toolExecutionRepository;
	private final CallEventRepository callEventRepository;
	private final ToolConsentPolicy toolConsentPolicy;
	private final ToolRegistry toolRegistry;
	private final TrustedToolExecutionWriter trustedToolExecutionWriter;
	private final JsonMapper jsonMapper;
	private final ExecutionMetrics executionMetrics;

	public ExecutionGateway(
			ToolExecutionRepository toolExecutionRepository,
			CallEventRepository callEventRepository,
			ToolConsentPolicy toolConsentPolicy,
			ToolRegistry toolRegistry,
			TrustedToolExecutionWriter trustedToolExecutionWriter,
			JsonMapper jsonMapper,
			ExecutionMetrics executionMetrics) {
		this.toolExecutionRepository = toolExecutionRepository;
		this.callEventRepository = callEventRepository;
		this.toolConsentPolicy = toolConsentPolicy;
		this.toolRegistry = toolRegistry;
		this.trustedToolExecutionWriter = trustedToolExecutionWriter;
		this.jsonMapper = jsonMapper;
		this.executionMetrics = executionMetrics;
	}

	public ExecutionOutcome execute(ExecuteToolRequest request) {
		ToolArgumentGuard.check(request.arguments());
		Optional<StoredExecution> existing = toolExecutionRepository.find(request.executionId());
		if (existing.isPresent()) {
			return replay(existing.get(), request);
		}

		List<AdmittedCallEvent> timeline = callEventRepository.findAdmittedByCallIdOrderBySequenceNumber(request.callId());
		long watermark = sequenceWatermark(timeline);
		String argumentsJson = argumentsJson(request.arguments());
		Optional<Set<String>> required = toolConsentPolicy.requiredScopes(request.toolName());
		ToolExecutor executor = toolRegistry.find(request.toolName());
		if (required.isEmpty()) {
			return record(deny(request, argumentsJson, customerReference(timeline), watermark,
					ExecutionReason.UNKNOWN_TOOL, Set.of(), Set.of()));
		}
		if (executor == null) {
			return record(deny(request, argumentsJson, customerReference(timeline), watermark,
					ExecutionReason.NO_EXECUTOR, required.get(), Set.of()));
		}
		AccountReferenceArguments.requireAccountRef(request.arguments());

		Set<String> requiredScopes = required.get();
		Set<String> granted = EnforcementConsent.from(timeline).grantedScopes();
		LinkedHashSet<String> missing = new LinkedHashSet<>();
		for (String scope : requiredScopes) {
			if (!granted.contains(scope)) {
				missing.add(scope);
			}
		}
		if (!missing.isEmpty()) {
			return record(deny(request, argumentsJson, customerReference(timeline), watermark,
					ExecutionReason.MISSING_CONSENT, requiredScopes, missing));
		}

		String customerReference = customerReference(timeline);
		if (customerReference == null || customerReference.isBlank()) {
			throw new IllegalStateException("Trusted consent is missing a customer reference");
		}
		ExecutionClaim claim = claim(new ExecutionInsert(
				request.executionId(),
				request.callId(),
				request.actionId(),
				request.toolName(),
				argumentsJson,
				customerReference,
				ExecutionState.EXECUTING,
				ExecutionReason.CONSENT_SATISFIED,
				scopesJson(requiredScopes),
				scopesJson(Set.of()),
				watermark,
				null,
				null,
				null,
				null));
		if (claim.kind() != ExecutionClaim.Kind.CLAIMED) {
			return ExecutionOutcome.duplicate(claim.execution());
		}
		return runClaimed(claim.execution(), request.arguments());
	}

	private ExecutionOutcome replay(StoredExecution stored, ExecuteToolRequest request) {
		if (!stored.sameAttempt(request.callId(), request.actionId(), request.toolName())
				|| !jsonMapper.readTree(stored.argumentsJson()).equals(jsonMapper.readTree(argumentsJson(request.arguments())))) {
			throw new ExecutionConflictException(
					"Execution ID " + request.executionId() + " is already associated with different content");
		}
		log.info("Duplicate execution {}", request.executionId());
		return ExecutionOutcome.duplicate(stored);
	}

	private ExecutionOutcome record(ExecutionInsert insert) {
		ExecutionClaim claim = claim(insert);
		if (claim.kind() == ExecutionClaim.Kind.DUPLICATE) {
			return ExecutionOutcome.duplicate(claim.execution());
		}
		executionMetrics.record(claim.execution().state());
		log.info("Recorded execution {} as {}", insert.executionId(), claim.execution().state());
		return ExecutionOutcome.recorded(claim.execution());
	}

	private ExecutionClaim claim(ExecutionInsert insert) {
		ExecutionClaim claim = toolExecutionRepository.claim(insert);
		for (int attempt = 0; attempt < 4 && claim.kind() == ExecutionClaim.Kind.RETRY; attempt++) {
			claim = toolExecutionRepository.claim(insert);
		}
		if (claim.kind() == ExecutionClaim.Kind.RETRY || claim.execution() == null) {
			throw new IllegalStateException("Could not record execution " + insert.executionId());
		}
		return claim;
	}

	private ExecutionOutcome runClaimed(StoredExecution execution, Map<String, Object> arguments) {
		ToolExecutor executor = toolRegistry.find(execution.toolName());
		if (executor == null) {
			throw new IllegalStateException("Missing executor for " + execution.toolName());
		}
		try {
			ToolExecutionResult result = executor.execute(arguments);
			if (!result.succeeded()) {
				return finish(execution, ExecutionState.FAILED, ExecutionReason.EXECUTION_FAILED,
						null, result.outcomeCode(), null);
			}
			try {
				UUID evidenceEventId = writeEvidence(execution, result);
				return finish(execution, ExecutionState.SUCCEEDED, ExecutionReason.CONSENT_SATISFIED,
						result.resultRef(), result.outcomeCode(), evidenceEventId);
			}
			catch (RuntimeException exception) {
				log.error("Trusted evidence was not recorded for execution {}", execution.executionId());
				return finish(execution, ExecutionState.OUTCOME_UNKNOWN, ExecutionReason.OUTCOME_UNKNOWN,
						result.resultRef(), result.outcomeCode(), null);
			}
		}
		catch (RuntimeException exception) {
			log.error("Simulated execution outcome is uncertain for {}", execution.executionId());
			return finish(execution, ExecutionState.OUTCOME_UNKNOWN, ExecutionReason.OUTCOME_UNKNOWN,
					null, null, null);
		}
	}

	private ExecutionOutcome finish(
			StoredExecution execution,
			ExecutionState state,
			ExecutionReason reason,
			String resultRef,
			String outcomeCode,
			UUID evidenceEventId) {
		StoredExecution finished = toolExecutionRepository.complete(
				execution.executionId(), state, reason, resultRef, outcomeCode, evidenceEventId);
		executionMetrics.record(state);
		log.info("Finished execution {} as {}", execution.executionId(), state);
		return ExecutionOutcome.recorded(finished);
	}

	private UUID writeEvidence(StoredExecution execution, ToolExecutionResult result) {
		UUID eventId = UUID.randomUUID();
		EventConflictException sequenceConflict = null;
		for (int attempt = 0; attempt < 3; attempt++) {
			long sequenceNumber = callEventRepository.nextSequenceNumber(execution.callId());
			try {
				trustedToolExecutionWriter.record(new TrustedToolExecution(
						eventId,
						execution.callId(),
						execution.customerReference(),
						sequenceNumber,
						Instant.now(),
						UUID.randomUUID(),
						execution.actionId(),
						execution.toolName(),
						Status.SUCCEEDED,
						result.resultRef(),
						result.outcomeCode(),
						null));
				return eventId;
			}
			catch (EventConflictException exception) {
				if (exception.getMessage() == null || !exception.getMessage().contains("Sequence number")) {
					throw exception;
				}
				sequenceConflict = exception;
			}
		}
		throw sequenceConflict;
	}

	private ExecutionInsert deny(
			ExecuteToolRequest request,
			String argumentsJson,
			String customerReference,
			long watermark,
			ExecutionReason reason,
			Set<String> requiredScopes,
			Set<String> missingScopes) {
		return new ExecutionInsert(
				request.executionId(),
				request.callId(),
				request.actionId(),
				request.toolName(),
				argumentsJson,
				customerReference,
				ExecutionState.DENIED,
				reason,
				scopesJson(requiredScopes),
				scopesJson(missingScopes),
				watermark,
				null,
				null,
				null,
				OffsetDateTime.now(ZoneOffset.UTC));
	}

	private String argumentsJson(Map<String, Object> arguments) {
		return jsonMapper.writeValueAsString(new TreeMap<>(arguments));
	}

	private String scopesJson(Set<String> scopes) {
		return jsonMapper.writeValueAsString(scopes.stream().sorted().toList());
	}

	private static long sequenceWatermark(List<AdmittedCallEvent> events) {
		long watermark = 0;
		for (AdmittedCallEvent event : events) {
			watermark = Math.max(watermark, event.event().sequenceNumber());
		}
		return watermark;
	}

	private static String customerReference(List<AdmittedCallEvent> events) {
		for (AdmittedCallEvent event : events) {
			if (event.admission() == EventAdmission.TRUSTED_WRITER
					&& (event.event().eventType() == EventType.CONSENT_GRANTED
							|| event.event().eventType() == EventType.CONSENT_REVOKED)) {
				return event.event().customerReference();
			}
		}
		if (events.isEmpty()) {
			return null;
		}
		return events.get(0).event().customerReference();
	}

}
