package com.vigilant.verification.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record VerificationFinding(
		String verifierName,
		VerificationCategory category,
		VerificationStatus status,
		Severity severity,
		String reasonCode,
		String description,
		List<UUID> evidenceEventIds,
		Map<String, Object> metadata) {

	public VerificationFinding {
		Objects.requireNonNull(verifierName, "verifierName");
		Objects.requireNonNull(category, "category");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(severity, "severity");
		Objects.requireNonNull(reasonCode, "reasonCode");
		Objects.requireNonNull(description, "description");
		evidenceEventIds = evidenceEventIds == null ? List.of() : List.copyOf(evidenceEventIds);
		metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
	}

}
