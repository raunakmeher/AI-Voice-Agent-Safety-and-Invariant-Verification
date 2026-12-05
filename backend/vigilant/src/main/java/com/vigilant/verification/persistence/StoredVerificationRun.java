package com.vigilant.verification.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.vigilant.verification.model.AuditStatus;
import com.vigilant.verification.model.TriggerSource;

public record StoredVerificationRun(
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
		List<String> decisionDrivers) {
}
