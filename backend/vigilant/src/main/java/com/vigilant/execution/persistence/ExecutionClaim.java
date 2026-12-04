package com.vigilant.execution.persistence;

public record ExecutionClaim(Kind kind, StoredExecution execution) {

	public enum Kind {
		CLAIMED,
		DUPLICATE,
		RETRY
	}

	public static ExecutionClaim claimed(StoredExecution execution) {
		return new ExecutionClaim(Kind.CLAIMED, execution);
	}

	public static ExecutionClaim duplicate(StoredExecution execution) {
		return new ExecutionClaim(Kind.DUPLICATE, execution);
	}

	public static ExecutionClaim retry() {
		return new ExecutionClaim(Kind.RETRY, null);
	}

}
