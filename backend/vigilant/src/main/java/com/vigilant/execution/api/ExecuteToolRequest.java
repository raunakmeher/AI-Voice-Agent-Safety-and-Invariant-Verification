package com.vigilant.execution.api;

import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record ExecuteToolRequest(
		@NotNull UUID executionId,
		@NotNull UUID callId,
		@NotNull UUID actionId,
		@NotBlank
		@Pattern(regexp = "^[A-Za-z][A-Za-z0-9._-]{0,99}$", message = "must be a token")
		String toolName,
		@NotNull Map<String, Object> arguments
) {
}
