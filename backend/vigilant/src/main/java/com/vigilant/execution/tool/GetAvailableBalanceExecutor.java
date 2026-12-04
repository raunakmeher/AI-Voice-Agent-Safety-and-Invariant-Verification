package com.vigilant.execution.tool;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Component;

import com.vigilant.execution.UncertainToolExecutionException;

/**
 * Illustrative balance lookup. It does not read a financial system.
 * {@code primary} succeeds with an opaque reference. Any other reference fails
 * without a result body. {@code fault} simulates an uncertain local outcome.
 */
@Component
public class GetAvailableBalanceExecutor implements ToolExecutor {

	private final AtomicInteger invocations = new AtomicInteger();

	@Override
	public String toolName() {
		return "getAvailableBalance";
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
		return ToolExecutionResult.success("SIMULATED_OK", "sim-balance");
	}

}
