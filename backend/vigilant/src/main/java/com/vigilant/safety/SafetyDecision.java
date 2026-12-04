package com.vigilant.safety;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable authorization result. The gate does not execute the tool.
 * <p>
 * {@code sequenceWatermark} is the highest {@code sequence_number} on the call
 * timeline that was evaluated. An empty timeline uses {@code 0}. A timeline
 * whose highest sequence is also {@code 0} has the same watermark.
 */
public record SafetyDecision(
		Outcome outcome,
		Reason reason,
		UUID callId,
		UUID actionId,
		String toolName,
		Set<String> requiredScopes,
		Set<String> missingScopes,
		long sequenceWatermark) {

	public enum Outcome {
		ALLOW,
		DENY
	}

	public enum Reason {
		CONSENT_SATISFIED,
		MISSING_CONSENT,
		UNKNOWN_TOOL
	}

	public SafetyDecision {
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(actionId, "actionId");
		Objects.requireNonNull(toolName, "toolName");
		if (toolName.isBlank()) {
			throw new IllegalArgumentException("toolName is required");
		}
		if (sequenceWatermark < 0) {
			throw new IllegalArgumentException("sequenceWatermark must be zero or positive");
		}
		requiredScopes = Set.copyOf(requiredScopes);
		missingScopes = Set.copyOf(missingScopes);
		switch (reason) {
			case CONSENT_SATISFIED -> {
				if (outcome != Outcome.ALLOW || requiredScopes.isEmpty() || !missingScopes.isEmpty()) {
					throw new IllegalArgumentException("allowed decisions require every scope and no missing scopes");
				}
			}
			case MISSING_CONSENT -> {
				if (outcome != Outcome.DENY || missingScopes.isEmpty() || !requiredScopes.containsAll(missingScopes)) {
					throw new IllegalArgumentException("missing consent must name the absent required scopes");
				}
			}
			case UNKNOWN_TOOL -> {
				if (outcome != Outcome.DENY || !requiredScopes.isEmpty() || !missingScopes.isEmpty()) {
					throw new IllegalArgumentException("an unknown tool has no consent scopes");
				}
			}
		}
	}

}
