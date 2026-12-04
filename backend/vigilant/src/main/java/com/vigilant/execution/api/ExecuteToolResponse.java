package com.vigilant.execution.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.vigilant.execution.ExecutionReason;
import com.vigilant.execution.ExecutionRecordStatus;
import com.vigilant.execution.ExecutionState;

public record ExecuteToolResponse(
		UUID executionId,
		ExecutionRecordStatus status,
		ExecutionState state,
		ExecutionReason reason,
		UUID callId,
		UUID actionId,
		String toolName,
		List<String> requiredScopes,
		List<String> missingScopes,
		long sequenceWatermark,
		@JsonInclude(JsonInclude.Include.NON_NULL) String outcomeCode,
		@JsonInclude(JsonInclude.Include.NON_NULL) String resultRef,
		Instant recordedAt,
		String message
) {

	public ExecuteToolResponse {
		Objects.requireNonNull(executionId, "executionId");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(actionId, "actionId");
		Objects.requireNonNull(toolName, "toolName");
		Objects.requireNonNull(requiredScopes, "requiredScopes");
		Objects.requireNonNull(missingScopes, "missingScopes");
		Objects.requireNonNull(recordedAt, "recordedAt");
		Objects.requireNonNull(message, "message");
		requiredScopes = List.copyOf(requiredScopes);
		missingScopes = List.copyOf(missingScopes);
	}

}
