package com.vigilant.verification.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.vigilant.execution.persistence.StoredExecution;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.safety.persistence.StoredSafetyDecision;

/**
 * Immutable snapshot of one call. Verifiers read it and do not change the event log.
 */
public record VerificationContext(
		UUID callId,
		List<AdmittedCallEvent> timeline,
		List<StoredSafetyDecision> decisions,
		List<StoredExecution> executions,
		boolean timelineComplete,
		long sequenceWatermark,
		String policyVersion) {

	public VerificationContext {
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(policyVersion, "policyVersion");
		timeline = List.copyOf(timeline);
		decisions = List.copyOf(decisions);
		executions = List.copyOf(executions);
	}

	public boolean hasEvent(EventType eventType) {
		return timeline.stream().anyMatch(event -> event.event().eventType() == eventType);
	}

	public Optional<AdmittedCallEvent> findEvent(UUID eventId) {
		return timeline.stream().filter(event -> event.event().eventId().equals(eventId)).findFirst();
	}

}
