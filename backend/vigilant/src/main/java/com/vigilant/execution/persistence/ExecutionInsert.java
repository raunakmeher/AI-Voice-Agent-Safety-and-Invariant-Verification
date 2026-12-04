package com.vigilant.execution.persistence;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.vigilant.execution.ExecutionReason;
import com.vigilant.execution.ExecutionState;

public record ExecutionInsert(
		UUID executionId,
		UUID callId,
		UUID actionId,
		String toolName,
		String argumentsJson,
		String customerReference,
		ExecutionState state,
		ExecutionReason reason,
		String requiredScopesJson,
		String missingScopesJson,
		long sequenceWatermark,
		String resultRef,
		String outcomeCode,
		UUID evidenceEventId,
		OffsetDateTime completedAt
) {
}
