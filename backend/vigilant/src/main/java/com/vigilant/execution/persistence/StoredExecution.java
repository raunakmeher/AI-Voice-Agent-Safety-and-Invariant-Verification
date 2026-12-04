package com.vigilant.execution.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.vigilant.execution.ExecutionReason;
import com.vigilant.execution.ExecutionState;

public record StoredExecution(
		UUID executionId,
		UUID callId,
		UUID actionId,
		String toolName,
		String argumentsJson,
		String customerReference,
		ExecutionState state,
		ExecutionReason reason,
		List<String> requiredScopes,
		List<String> missingScopes,
		long sequenceWatermark,
		String resultRef,
		String outcomeCode,
		UUID evidenceEventId,
		Instant createdAt,
		Instant completedAt
) {

	public StoredExecution {
		Objects.requireNonNull(executionId, "executionId");
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(actionId, "actionId");
		Objects.requireNonNull(toolName, "toolName");
		Objects.requireNonNull(argumentsJson, "argumentsJson");
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(requiredScopes, "requiredScopes");
		Objects.requireNonNull(missingScopes, "missingScopes");
		Objects.requireNonNull(createdAt, "createdAt");
		requiredScopes = List.copyOf(requiredScopes);
		missingScopes = List.copyOf(missingScopes);
	}

	public boolean sameAttempt(UUID callId, UUID actionId, String toolName) {
		return this.callId.equals(callId)
				&& this.actionId.equals(actionId)
				&& this.toolName.equals(toolName);
	}

}
