package com.vigilant.execution.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.vigilant.consent.ToolConsentPolicy;

@Component
public class ToolRegistry {

	private final Map<String, ToolExecutor> executors;

	public ToolRegistry(List<ToolExecutor> executors, ToolConsentPolicy policy) {
		Map<String, ToolExecutor> byName = new LinkedHashMap<>();
		for (ToolExecutor executor : executors) {
			if (!policy.knows(executor.toolName())) {
				throw new IllegalStateException(executor.toolName() + " is not in the consent policy");
			}
			if (byName.put(executor.toolName(), executor) != null) {
				throw new IllegalStateException("Duplicate executor for " + executor.toolName());
			}
		}
		if (!byName.keySet().equals(policy.toolNames())) {
			throw new IllegalStateException("Every policy tool needs its own simulated executor");
		}
		this.executors = Map.copyOf(byName);
	}

	public ToolExecutor find(String toolName) {
		return executors.get(toolName);
	}

}
