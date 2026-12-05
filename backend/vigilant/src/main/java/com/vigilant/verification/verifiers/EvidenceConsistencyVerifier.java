package com.vigilant.verification.verifiers;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.vigilant.execution.ExecutionState;
import com.vigilant.execution.persistence.StoredExecution;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;

@Component
public class EvidenceConsistencyVerifier implements Verifier {

	static final String NAME = "evidence-consistency";

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public VerificationCategory category() {
		return VerificationCategory.EVIDENCE;
	}

	@Override
	public Set<EventType> relevantEventTypes() {
		return Set.of(EventType.TOOL_EXECUTED, EventType.CONSENT_GRANTED, EventType.CONSENT_REVOKED, EventType.DISCLOSURE_PROVIDED);
	}

	@Override
	public int order() {
		return 5;
	}

	@Override
	public boolean applicable(VerificationContext context) {
		if (!context.executions().isEmpty()) {
			return true;
		}
		return context.timeline().stream().anyMatch(event -> event.event().eventType() == EventType.TOOL_EXECUTED || hasReference(event.event()));
	}

	@Override
	public List<VerificationFinding> evaluate(VerificationContext context) {
		List<VerificationFinding> findings = new ArrayList<>();
		for (AdmittedCallEvent admitted : context.timeline()) {
			checkReferences(context, admitted, findings);
			if (EvidenceSupport.legacyExecution(admitted)) {
				findings.add(finding(
						VerificationStatus.INCONCLUSIVE,
						Severity.MEDIUM,
						"LEGACY_EXECUTION_NOT_TRUSTED",
						"An unversioned execution event cannot establish trusted execution.",
						List.of(admitted.event().eventId()),
						java.util.Map.of()));
			}
			else if (EvidenceSupport.publicExecution(admitted)) {
				findings.add(finding(
						VerificationStatus.WARN,
						Severity.MEDIUM,
						"PUBLIC_EXECUTION_NOT_TRUSTED",
						"A public execution event is not trusted execution evidence.",
						List.of(admitted.event().eventId()),
						java.util.Map.of()));
			}
		}
		for (StoredExecution execution : context.executions()) {
			if (execution.state() != ExecutionState.SUCCEEDED) {
				continue;
			}
			AdmittedCallEvent evidence = execution.evidenceEventId() == null
					? null
					: context.findEvent(execution.evidenceEventId()).orElse(null);
			if (evidence == null || !EvidenceSupport.trustedSucceeded(evidence)) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.HIGH,
						"MISSING_TRUSTED_EVIDENCE",
						"A successful execution ledger row has no matching trusted execution event.",
						execution.evidenceEventId() == null ? List.of() : List.of(execution.evidenceEventId()),
						EvidenceSupport.toolMeta(execution.toolName(), execution.actionId())));
				continue;
			}
			String status = EvidenceSupport.text(evidence.event(), "status");
			String outcome = EvidenceSupport.text(evidence.event(), "outcomeCode");
			String toolName = EvidenceSupport.text(evidence.event(), "toolName");
			UUID actionId = EvidenceSupport.uuid(evidence.event(), "actionId");
			boolean outcomeMismatch = execution.outcomeCode() != null && outcome != null && !execution.outcomeCode().equals(outcome);
			boolean identityMismatch = (toolName != null && !toolName.equals(execution.toolName()))
					|| (actionId != null && !actionId.equals(execution.actionId()))
					|| (status != null && !"SUCCEEDED".equals(status));
			if (outcomeMismatch || identityMismatch) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.HIGH,
						"EXECUTION_STATUS_MISMATCH",
						"The trusted execution event does not match the execution ledger outcome.",
						List.of(evidence.event().eventId()),
						EvidenceSupport.toolMeta(execution.toolName(), execution.actionId())));
			}
		}
		for (AdmittedCallEvent admitted : context.timeline()) {
			if (!EvidenceSupport.trustedSucceeded(admitted)) {
				continue;
			}
			UUID eventId = admitted.event().eventId();
			boolean matched = context.executions().stream().anyMatch(execution -> eventId.equals(execution.evidenceEventId())
					&& execution.state() == ExecutionState.SUCCEEDED);
			if (!matched) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.HIGH,
						"EXECUTION_WITHOUT_LEDGER",
						"A trusted execution event has no matching successful ledger row.",
						List.of(eventId),
						java.util.Map.of()));
			}
		}
		if (findings.isEmpty()) {
			findings.add(finding(
					VerificationStatus.PASS,
					Severity.INFO,
					"EVIDENCE_CONSISTENT",
					"Event references and trusted execution records agree. The event log was not modified.",
					List.of(),
					java.util.Map.of()));
		}
		return List.copyOf(findings);
	}

	private void checkReferences(VerificationContext context, AdmittedCallEvent admitted, List<VerificationFinding> findings) {
		CallEvent event = admitted.event();
		List<UUID> references = new ArrayList<>(EvidenceSupport.uuidList(event, "evidenceEventIds"));
		UUID causedBy = EvidenceSupport.uuid(event, "causedByEventId");
		if (causedBy != null) {
			references.add(causedBy);
		}
		for (UUID reference : references) {
			if (reference.equals(event.eventId())) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.HIGH,
						"SELF_REFERENCING_EVIDENCE",
						"An event lists its own identifier as supporting evidence.",
						List.of(event.eventId()),
						java.util.Map.of()));
				continue;
			}
			AdmittedCallEvent target = context.findEvent(reference).orElse(null);
			if (target == null) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.HIGH,
						"MISSING_REFERENCED_EVENT",
						"An evidence reference does not point at an event on this call.",
						List.of(event.eventId(), reference),
						java.util.Map.of("field", "evidence")));
				continue;
			}
			if (target.event().sequenceNumber() > event.sequenceNumber()) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.MEDIUM,
						"REFERENCE_AFTER_SOURCE",
						"An evidence reference points at a later event.",
						List.of(event.eventId(), reference),
						java.util.Map.of()));
			}
		}
	}

	private static boolean hasReference(CallEvent event) {
		return !EvidenceSupport.uuidList(event, "evidenceEventIds").isEmpty()
				|| EvidenceSupport.uuid(event, "causedByEventId") != null;
	}

}
