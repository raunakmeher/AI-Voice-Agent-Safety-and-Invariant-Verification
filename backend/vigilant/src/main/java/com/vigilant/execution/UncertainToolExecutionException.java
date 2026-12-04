package com.vigilant.execution;

/**
 * The local simulated executor could not say whether the operation finished.
 * The gateway records this and does not call the executor again.
 */
public class UncertainToolExecutionException extends RuntimeException {

	public UncertainToolExecutionException(String toolName) {
		super("Simulated outcome is uncertain for " + toolName);
	}

}
