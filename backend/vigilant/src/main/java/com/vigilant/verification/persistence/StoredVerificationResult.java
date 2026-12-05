package com.vigilant.verification.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationStatus;

public record StoredVerificationResult(
		UUID verificationId,
		UUID runId,
		UUID callId,
		String verifierName,
		VerificationCategory category,
		VerificationStatus status,
		Severity severity,
		String reasonCode,
		String description,
		List<UUID> evidenceEventIds,
		Map<String, Object> metadata,
		Instant evaluatedAt) {
}
