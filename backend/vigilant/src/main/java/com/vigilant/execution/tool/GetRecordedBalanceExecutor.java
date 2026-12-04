package com.vigilant.execution.tool;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Component;

import com.vigilant.execution.UncertainToolExecutionException;

/**
 * Illustrative multi-scope tool. It does not retrieve a call recording.
 * The result is an opaque acknowledgement, not recording content.
 */
@Component
public class GetRecordedBalanceExecutor implements ToolExecutor {

	private final AtomicInteger invocations = new AtomicInteger();

	@Override
	public String toolName() {
		return "getRecordedBalance";
	}

	public int invocations() {
		return invocations.get();
	}

	@Override
	public ToolExecutionResult execute(Map<String, Object> arguments) {
		invocations.incrementAndGet();
		String accountRef = AccountReferenceArguments.requireAccountRef(arguments);
		if (AccountReferenceArguments.FAULT.equals(accountRef)) {
			throw new UncertainToolExecutionException(toolName());
		}
		if (!AccountReferenceArguments.PRIMARY.equals(accountRef)) {
			return ToolExecutionResult.failed("UNKNOWN_REFERENCE");
		}
		return ToolExecutionResult.success("SIMULATED_OK", "sim-recorded-balance");
	}

}
