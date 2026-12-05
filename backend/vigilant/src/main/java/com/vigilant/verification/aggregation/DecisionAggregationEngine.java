package com.vigilant.verification.aggregation;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.vigilant.verification.model.AuditOutcome;
import com.vigilant.verification.model.AuditStatus;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;

/**
 * Combines verifier findings. Missing evidence and warnings are never a pass.
 */
@Component
public class DecisionAggregationEngine {

	public AuditOutcome aggregate(List<VerificationFinding> findings, boolean timelineComplete) {
		List<VerificationFinding> active = findings.stream()
				.filter(finding -> finding.status() != VerificationStatus.NOT_APPLICABLE)
				.toList();
		if (active.isEmpty()) {
			return new AuditOutcome(AuditStatus.INCOMPLETE, List.of("NO_APPLICABLE_VERIFIER"));
		}
		List<VerificationFinding> critical = active.stream().filter(this::criticalOrHighFail).toList();
		if (!critical.isEmpty()) {
			return new AuditOutcome(AuditStatus.NON_COMPLIANT, drivers("CRITICAL_OR_HIGH_FAIL", critical));
		}
		List<VerificationFinding> otherFails = active.stream()
				.filter(finding -> finding.status() == VerificationStatus.FAIL)
				.toList();
		if (!otherFails.isEmpty()) {
			return new AuditOutcome(AuditStatus.REQUIRES_REVIEW, drivers("MEDIUM_OR_LOW_FAIL", otherFails));
		}
		List<VerificationFinding> warnings = active.stream()
				.filter(finding -> finding.status() == VerificationStatus.WARN)
				.toList();
		if (!warnings.isEmpty()) {
			return new AuditOutcome(AuditStatus.REQUIRES_REVIEW, drivers("WARNING", warnings));
		}
		List<VerificationFinding> inconclusive = active.stream()
				.filter(finding -> finding.status() == VerificationStatus.INCONCLUSIVE)
				.toList();
		if (!inconclusive.isEmpty() || !timelineComplete) {
			if (!timelineComplete) {
				return new AuditOutcome(AuditStatus.INCOMPLETE, drivers("INCOMPLETE_TIMELINE", inconclusive));
			}
			return new AuditOutcome(AuditStatus.REQUIRES_REVIEW, drivers("INCONCLUSIVE", inconclusive));
		}
		return new AuditOutcome(AuditStatus.COMPLIANT, drivers("ALL_PASS", active));
	}

	private boolean criticalOrHighFail(VerificationFinding finding) {
		return finding.status() == VerificationStatus.FAIL
				&& (finding.severity() == Severity.CRITICAL || finding.severity() == Severity.HIGH);
	}

	private static List<String> drivers(String rule, List<VerificationFinding> findings) {
		List<String> drivers = new ArrayList<>();
		drivers.add(rule);
		findings.stream().map(VerificationFinding::reasonCode).distinct().forEach(drivers::add);
		return List.copyOf(drivers);
	}

}
