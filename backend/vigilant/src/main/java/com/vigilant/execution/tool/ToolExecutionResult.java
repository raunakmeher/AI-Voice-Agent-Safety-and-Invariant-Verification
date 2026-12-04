package com.vigilant.execution.tool;

import java.util.Objects;

public record ToolExecutionResult(boolean succeeded, String outcomeCode, String resultRef) {

	public ToolExecutionResult {
		Objects.requireNonNull(outcomeCode, "outcomeCode");
		if (!succeeded) {
			resultRef = null;
		}
	}

	public static ToolExecutionResult success(String outcomeCode, String resultRef) {
		return new ToolExecutionResult(true, outcomeCode, resultRef);
	}

	public static ToolExecutionResult failed(String outcomeCode) {
		return new ToolExecutionResult(false, outcomeCode, null);
	}

}
