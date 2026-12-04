package com.vigilant.execution.tool;

import java.util.Map;

public interface ToolExecutor {

	String toolName();

	ToolExecutionResult execute(Map<String, Object> arguments);

}
