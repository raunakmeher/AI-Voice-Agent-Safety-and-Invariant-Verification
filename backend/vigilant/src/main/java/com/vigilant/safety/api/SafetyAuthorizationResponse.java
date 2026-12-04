package com.vigilant.safety.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.vigilant.safety.SafetyAuthorizationStatus;
import com.vigilant.safety.SafetyDecision.Outcome;
import com.vigilant.safety.SafetyDecision.Reason;

public record SafetyAuthorizationResponse(
		UUID decisionId,
		SafetyAuthorizationStatus status,
		Outcome outcome,
		Reason reason,
		UUID callId,
		UUID actionId,
		String toolName,
		List<String> requiredScopes,
		List<String> missingScopes,
		long sequenceWatermark,
		Instant decidedAt,
		String message
) {

	public SafetyAuthorizationResponse {
		Objects.requireNonNull(decisionId, "decisionId");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(actionId, "actionId");
		Objects.requireNonNull(toolName, "toolName");
		Objects.requireNonNull(requiredScopes, "requiredScopes");
		Objects.requireNonNull(missingScopes, "missingScopes");
		Objects.requireNonNull(decidedAt, "decidedAt");
		Objects.requireNonNull(message, "message");
		requiredScopes = List.copyOf(requiredScopes);
		missingScopes = List.copyOf(missingScopes);
	}

}
