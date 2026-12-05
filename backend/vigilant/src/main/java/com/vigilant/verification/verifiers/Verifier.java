package com.vigilant.verification.verifiers;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.vigilant.ingestion.domain.EventType;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;

public interface Verifier {

	String name();

	VerificationCategory category();

	Set<EventType> relevantEventTypes();

	int order();

	boolean applicable(VerificationContext context);

	List<VerificationFinding> evaluate(VerificationContext context);

	default VerificationFinding finding(
			VerificationStatus status,
			Severity severity,
			String reasonCode,
			String description,
			List<UUID> evidenceEventIds,
			Map<String, Object> metadata) {
		return new VerificationFinding(
				name(),
				category(),
				status,
				severity,
				reasonCode,
				description,
				evidenceEventIds,
				metadata);
	}

}
