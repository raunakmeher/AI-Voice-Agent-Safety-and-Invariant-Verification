package com.vigilant.verification.model;

import java.util.List;
import java.util.Objects;

public record AuditOutcome(AuditStatus status, List<String> drivers) {

	public AuditOutcome {
		Objects.requireNonNull(status, "status");
		drivers = drivers == null ? List.of() : List.copyOf(drivers);
	}

}
