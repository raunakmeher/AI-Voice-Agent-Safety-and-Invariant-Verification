package com.vigilant.safety.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.vigilant.safety.SafetyDecision.Outcome;
import com.vigilant.safety.SafetyDecision.Reason;

public record StoredSafetyDecision(
		UUID decisionId,
		UUID callId,
		UUID actionId,
		String toolName,
		Outcome outcome,
		Reason reason,
		List<String> requiredScopes,
		List<String> missingScopes,
		long sequenceWatermark,
		Instant decidedAt
) {

	public StoredSafetyDecision {
		Objects.requireNonNull(decisionId, "decisionId");
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(actionId, "actionId");
		Objects.requireNonNull(toolName, "toolName");
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(requiredScopes, "requiredScopes");
		Objects.requireNonNull(missingScopes, "missingScopes");
		Objects.requireNonNull(decidedAt, "decidedAt");
		requiredScopes = List.copyOf(requiredScopes);
		missingScopes = List.copyOf(missingScopes);
	}

	public boolean sameAttempt(UUID callId, UUID actionId, String toolName) {
		return this.callId.equals(callId) && this.actionId.equals(actionId) && this.toolName.equals(toolName);
	}

}
