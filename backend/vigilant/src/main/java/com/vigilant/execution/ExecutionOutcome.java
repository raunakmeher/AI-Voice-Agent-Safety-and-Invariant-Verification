package com.vigilant.execution;

import org.springframework.http.HttpStatus;

import com.vigilant.execution.api.ExecuteToolResponse;
import com.vigilant.execution.persistence.StoredExecution;

public record ExecutionOutcome(HttpStatus httpStatus, ExecuteToolResponse response) {

	public static ExecutionOutcome recorded(StoredExecution execution) {
		return new ExecutionOutcome(statusFor(execution.state()), response(execution, ExecutionRecordStatus.RECORDED));
	}

	public static ExecutionOutcome duplicate(StoredExecution execution) {
		return new ExecutionOutcome(HttpStatus.OK, response(execution, ExecutionRecordStatus.DUPLICATE));
	}

	private static HttpStatus statusFor(ExecutionState state) {
		if (state == ExecutionState.DENIED) {
			return HttpStatus.FORBIDDEN;
		}
		return HttpStatus.CREATED;
	}

	private static ExecuteToolResponse response(StoredExecution execution, ExecutionRecordStatus status) {
		return new ExecuteToolResponse(
				execution.executionId(),
				status,
				execution.state(),
				execution.reason(),
				execution.callId(),
				execution.actionId(),
				execution.toolName(),
				execution.requiredScopes(),
				execution.missingScopes(),
				execution.sequenceWatermark(),
				execution.outcomeCode(),
				execution.resultRef(),
				execution.createdAt(),
				message(status, execution.state()));
	}

	private static String message(ExecutionRecordStatus status, ExecutionState state) {
		if (status == ExecutionRecordStatus.DUPLICATE) {
			return "Identical execution attempt already recorded.";
		}
		return switch (state) {
			case SUCCEEDED -> "Simulated tool execution recorded. This is not a financial transaction.";
			case FAILED -> "Simulated tool execution failed. No successful execution evidence was recorded.";
			case DENIED -> "Execution denied. This does not execute the tool.";
			case EXECUTING -> "Execution attempt is already in progress. The tool was not run again.";
			case OUTCOME_UNKNOWN -> "Execution outcome is uncertain. The tool was not run again.";
		};
	}

}
