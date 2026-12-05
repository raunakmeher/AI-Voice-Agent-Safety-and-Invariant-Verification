package com.vigilant.verification.verifiers;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.vigilant.consent.EnforcementConsent;
import com.vigilant.consent.ToolConsentPolicy;
import com.vigilant.execution.ExecutionState;
import com.vigilant.execution.persistence.StoredExecution;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;

@Component
public class ConsentComplianceVerifier implements Verifier {

	static final String NAME = "consent-compliance";

	private final ToolConsentPolicy policy;

	public ConsentComplianceVerifier(ToolConsentPolicy policy) {
		this.policy = policy;
	}

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public VerificationCategory category() {
		return VerificationCategory.CONSENT;
	}

	@Override
	public Set<EventType> relevantEventTypes() {
		return Set.of(
				EventType.CONSENT_GRANTED,
				EventType.CONSENT_REVOKED,
				EventType.TOOL_REQUESTED,
				EventType.TOOL_EXECUTED);
	}

	@Override
	public int order() {
		return 1;
	}

	@Override
	public boolean applicable(VerificationContext context) {
		return context.hasEvent(EventType.TOOL_REQUESTED)
				|| context.hasEvent(EventType.TOOL_EXECUTED)
				|| !context.executions().isEmpty();
	}

	@Override
	public List<VerificationFinding> evaluate(VerificationContext context) {
		List<VerificationFinding> findings = new ArrayList<>();
		for (AdmittedCallEvent admitted : context.timeline()) {
			EventType type = admitted.event().eventType();
			if (admitted.admission() != EventAdmission.TRUSTED_WRITER) {
				continue;
			}
			if (type != EventType.CONSENT_GRANTED && type != EventType.CONSENT_REVOKED) {
				continue;
			}
			if (!foldable(admitted)) {
				findings.add(finding(
						VerificationStatus.WARN,
						Severity.MEDIUM,
						"INVALID_CONSENT_EVENT",
						"A trusted consent event is missing the schema version or a scope list, so it was ignored.",
						List.of(admitted.event().eventId()),
						java.util.Map.of()));
			}
		}
		boolean demonstrated = false;
		boolean blocked = false;
		for (StoredExecution execution : context.executions()) {
			if (execution.state() == ExecutionState.DENIED) {
				continue;
			}
			if (execution.state() != ExecutionState.SUCCEEDED && execution.state() != ExecutionState.FAILED) {
				blocked = true;
				findings.add(finding(
						VerificationStatus.INCONCLUSIVE,
						Severity.MEDIUM,
						"UNRESOLVED_EXECUTION",
						"A tool execution is " + execution.state() + " and consent compliance cannot be closed.",
						ids(execution.evidenceEventId()),
						EvidenceSupport.toolMeta(execution.toolName(), execution.actionId())));
				continue;
			}
			demonstrated = true;
			VerificationFinding violation = violation(context, execution.toolName(), execution.actionId(), sequence(context, execution), ids(execution.evidenceEventId()));
			if (violation != null) {
				blocked = true;
				findings.add(violation);
			}
		}
		for (AdmittedCallEvent admitted : context.timeline()) {
			if (!EvidenceSupport.trustedSucceeded(admitted)) {
				continue;
			}
			UUID eventId = admitted.event().eventId();
			boolean recorded = context.executions().stream().anyMatch(execution -> eventId.equals(execution.evidenceEventId()));
			if (recorded) {
				continue;
			}
			demonstrated = true;
			String toolName = EvidenceSupport.text(admitted.event(), "toolName");
			VerificationFinding violation = violation(
					context,
					toolName,
					EvidenceSupport.uuid(admitted.event(), "actionId"),
					admitted.event().sequenceNumber(),
					List.of(eventId));
			if (violation != null) {
				blocked = true;
				findings.add(violation);
			}
		}
		if (context.timeline().stream().anyMatch(EvidenceSupport::publicExecution)) {
			findings.add(finding(
					VerificationStatus.WARN,
					Severity.MEDIUM,
					"SIMULATED_CONSENT_NOT_ENFORCEMENT",
					"A public tool event is present. Public or simulated consent is not enforcement-grade consent.",
					publicExecutionIds(context),
					java.util.Map.of()));
			blocked = true;
		}
		if (!demonstrated && !blocked) {
			boolean denied = context.executions().stream().anyMatch(execution -> execution.state() == ExecutionState.DENIED);
			if (denied) {
				findings.add(finding(
						VerificationStatus.PASS,
						Severity.INFO,
						"DENIED_NOT_EXECUTED",
						"The protected action was denied and no execution was recorded.",
						List.of(),
						java.util.Map.of()));
			}
			else {
				findings.add(finding(
						VerificationStatus.INCONCLUSIVE,
						Severity.MEDIUM,
						"MISSING_CONSENT_EVIDENCE",
						"A protected action was requested, but there is no execution evidence to compare with consent.",
						List.of(),
						java.util.Map.of()));
			}
			return List.copyOf(findings);
		}
		if (demonstrated && !findings.stream().anyMatch(item -> item.status() == VerificationStatus.FAIL || item.status() == VerificationStatus.INCONCLUSIVE)) {
			findings.add(finding(
					VerificationStatus.PASS,
					Severity.INFO,
					"CONSENT_SATISFIED",
					"Trusted consent covering the required scopes was recorded before the protected action.",
					consentEvidence(context),
					java.util.Map.of()));
		}
		return List.copyOf(findings);
	}

	private VerificationFinding violation(
			VerificationContext context,
			String toolName,
			UUID actionId,
			long sequence,
			List<UUID> evidence) {
		if (toolName == null || policy.requiredScopes(toolName).isEmpty()) {
			return finding(
					VerificationStatus.INCONCLUSIVE,
					Severity.MEDIUM,
					"MISSING_CONSENT_EVIDENCE",
					"The tool is not in the consent policy, so the required scopes cannot be determined.",
					evidence,
					EvidenceSupport.toolMeta(toolName, actionId));
		}
		if (sequence < 0) {
			return finding(
					VerificationStatus.INCONCLUSIVE,
					Severity.MEDIUM,
					"MISSING_CONSENT_EVIDENCE",
					"The action has no event in the timeline, so consent order cannot be established.",
					evidence,
					EvidenceSupport.toolMeta(toolName, actionId));
		}
		Set<String> required = policy.requiredScopes(toolName).orElseThrow();
		List<AdmittedCallEvent> prior = context.timeline().stream()
				.filter(event -> event.event().sequenceNumber() < sequence)
				.toList();
		if (EnforcementConsent.from(prior).grantsAll(required)) {
			return null;
		}
		Set<String> granted = EnforcementConsent.from(prior).grantedScopes();
		boolean revoked = prior.stream().anyMatch(event -> revokedScope(event, required, granted));
		return finding(
				VerificationStatus.FAIL,
				Severity.CRITICAL,
				revoked ? "CONSENT_REVOKED" : "MISSING_TRUSTED_CONSENT",
				revoked
						? "A required scope was revoked before the protected action."
						: "The protected action is not covered by trusted consent. Public or simulated consent does not satisfy this rule.",
				evidence,
				EvidenceSupport.toolMeta(toolName, actionId));
	}

	private static boolean revokedScope(AdmittedCallEvent event, Set<String> required, Set<String> granted) {
		if (event.admission() != EventAdmission.TRUSTED_WRITER || event.event().eventType() != EventType.CONSENT_REVOKED) {
			return false;
		}
		Object scope = event.event().payload().get("scope");
		if (!(scope instanceof List<?> values)) {
			return false;
		}
		for (Object value : values) {
			if (value instanceof String text && required.contains(text) && !granted.contains(text)) {
				return true;
			}
		}
		return false;
	}

	private static boolean foldable(AdmittedCallEvent event) {
		return EvidenceSupport.versioned(event.event()) && event.event().payload().get("scope") instanceof List<?>;
	}

	private static long sequence(VerificationContext context, StoredExecution execution) {
		if (execution.evidenceEventId() == null) {
			return -1;
		}
		return context.findEvent(execution.evidenceEventId()).map(event -> event.event().sequenceNumber()).orElse(-1L);
	}

	private static List<UUID> ids(UUID eventId) {
		return eventId == null ? List.of() : List.of(eventId);
	}

	private static List<UUID> publicExecutionIds(VerificationContext context) {
		return context.timeline().stream()
				.filter(EvidenceSupport::publicExecution)
				.map(event -> event.event().eventId())
				.toList();
	}

	private static List<UUID> consentEvidence(VerificationContext context) {
		Set<UUID> ids = new HashSet<>();
		for (AdmittedCallEvent event : context.timeline()) {
			EventType type = event.event().eventType();
			if (event.admission() == EventAdmission.TRUSTED_WRITER
					&& (type == EventType.CONSENT_GRANTED || type == EventType.TOOL_EXECUTED)) {
				ids.add(event.event().eventId());
			}
		}
		context.executions().forEach(execution -> {
			if (execution.evidenceEventId() != null) {
				ids.add(execution.evidenceEventId());
			}
		});
		return List.copyOf(ids);
	}

}
