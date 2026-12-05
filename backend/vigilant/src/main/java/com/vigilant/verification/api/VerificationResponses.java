package com.vigilant.verification.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.vigilant.verification.model.AuditStatus;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.TriggerSource;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationStatus;

public final class VerificationResponses {

	private VerificationResponses() {
	}

	public record VerificationResultResponse(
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

	public record VerificationRunResponse(
			UUID runId,
			UUID callId,
			String runStatus,
			AuditStatus auditStatus,
			Instant startedAt,
			Instant completedAt,
			String policyVersion,
			int verifiersExecuted,
			int passCount,
			int failCount,
			int warnCount,
			int inconclusiveCount,
			long sequenceWatermark,
			boolean timelineComplete,
			TriggerSource triggerSource,
			List<String> decisionDrivers,
			List<VerificationResultResponse> results) {
	}

	public record VerificationHistoryResponse(
			UUID callId,
			int page,
			int size,
			long total,
			List<VerificationRunResponse> runs) {
	}

}
