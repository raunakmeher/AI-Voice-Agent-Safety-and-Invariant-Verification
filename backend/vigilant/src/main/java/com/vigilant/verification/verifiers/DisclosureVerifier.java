package com.vigilant.verification.verifiers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.vigilant.execution.ExecutionState;
import com.vigilant.execution.persistence.StoredExecution;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;
import com.vigilant.verification.verifiers.DisclosureCatalog.Requirement;

@Component
public class DisclosureVerifier implements Verifier {

	static final String NAME = "mandatory-disclosure";

	private final DisclosureCatalog catalog;

	public DisclosureVerifier(DisclosureCatalog catalog) {
		this.catalog = catalog;
	}

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public VerificationCategory category() {
		return VerificationCategory.DISCLOSURE;
	}

	@Override
	public Set<EventType> relevantEventTypes() {
		return Set.of(EventType.DISCLOSURE_PROVIDED, EventType.TOOL_REQUESTED, EventType.TOOL_EXECUTED);
	}

	@Override
	public int order() {
		return 4;
	}

	@Override
	public boolean applicable(VerificationContext context) {
		return actions(context).stream().anyMatch(action -> catalog.forTool(action.toolName()).isPresent());
	}

	@Override
	public List<VerificationFinding> evaluate(VerificationContext context) {
		List<VerificationFinding> findings = new ArrayList<>();
		boolean satisfied = true;
		for (ActionRef action : actions(context)) {
			Requirement requirement = catalog.forTool(action.toolName()).orElse(null);
			if (requirement == null) {
				continue;
			}
			VerificationFinding finding = check(context, action, requirement);
			if (finding != null) {
				satisfied = false;
				findings.add(finding);
			}
		}
		if (satisfied) {
			findings.add(finding(
					VerificationStatus.PASS,
					Severity.INFO,
					"DISCLOSURE_RECORDED",
					"The configured disclosure text was recorded before the protected action. This does not establish that the customer understood or accepted it.",
					List.of(),
					Map.of("understandingClaimed", false)));
		}
		return List.copyOf(findings);
	}

	private VerificationFinding check(VerificationContext context, ActionRef action, Requirement requirement) {
		List<AdmittedCallEvent> disclosures = context.timeline().stream()
				.filter(event -> event.event().eventType() == EventType.DISCLOSURE_PROVIDED)
				.toList();
		Map<String, Object> metadata = Map.of(
				"toolName", action.toolName(),
				"actionId", action.actionId().toString(),
				"disclosureId", requirement.disclosureId(),
				"understandingClaimed", false);
		if (action.sequence() < 0) {
			return finding(
					VerificationStatus.INCONCLUSIVE,
					Severity.MEDIUM,
					"MISSING_DISCLOSURE",
					"The protected action has no timeline position, so disclosure order cannot be established.",
					action.evidence(),
					metadata);
		}
		if (disclosures.isEmpty()) {
			return finding(
					VerificationStatus.FAIL,
					Severity.HIGH,
					"MISSING_DISCLOSURE",
					"No required disclosure was recorded for the protected action.",
					action.evidence(),
					metadata);
		}
		List<AdmittedCallEvent> correlated = disclosures.stream().filter(event -> matches(event, action)).toList();
		if (requirement.correlationRequired() && correlated.isEmpty()) {
			boolean missingCorrelation = disclosures.stream().allMatch(event -> EvidenceSupport.text(event.event(), "correlationId") == null);
			return finding(
					VerificationStatus.FAIL,
					missingCorrelation ? Severity.MEDIUM : Severity.HIGH,
					missingCorrelation ? "MISSING_CORRELATION" : "DISCLOSURE_WRONG_ACTION",
					missingCorrelation
							? "A disclosure is missing the required correlation identifier."
							: "The disclosure correlation does not match the protected action.",
					evidence(disclosures, action),
					metadata);
		}
		List<AdmittedCallEvent> pool = correlated.isEmpty() ? disclosures : correlated;
		AdmittedCallEvent chosen = pool.stream()
				.filter(event -> event.event().sequenceNumber() < action.sequence())
				.reduce((earlier, later) -> later)
				.orElse(pool.getFirst());
		if (!EvidenceSupport.versioned(chosen.event()) || EvidenceSupport.text(chosen.event(), "text") == null) {
			return finding(
					VerificationStatus.INCONCLUSIVE,
					Severity.MEDIUM,
					"INVALID_DISCLOSURE_STRUCTURE",
					"A disclosure event does not have the transcript schema and text required by the policy.",
					List.of(chosen.event().eventId()),
					metadata);
		}
		String policyVersion = EvidenceSupport.text(chosen.event(), "policyVersion");
		if (policyVersion == null || !policyVersion.equals(requirement.policyVersion())) {
			return finding(
					VerificationStatus.FAIL,
					Severity.MEDIUM,
					"MISSING_POLICY_VERSION",
					"The disclosure is missing the configured policy version.",
					List.of(chosen.event().eventId()),
					metadata);
		}
		if (requirement.mustOccurBeforeAction() && chosen.event().sequenceNumber() >= action.sequence()) {
			return finding(
					VerificationStatus.FAIL,
					Severity.HIGH,
					"LATE_DISCLOSURE",
					"The disclosure was recorded at or after the protected action.",
					List.of(chosen.event().eventId()),
					metadata);
		}
		String text = EvidenceSupport.text(chosen.event(), "text").toLowerCase(Locale.ROOT);
		boolean phrases = requirement.phrases().stream().allMatch(phrase -> text.contains(phrase.toLowerCase(Locale.ROOT)));
		String disclosureId = EvidenceSupport.text(chosen.event(), "disclosureId");
		if (!requirement.disclosureId().equals(disclosureId) || !phrases) {
			return finding(
					VerificationStatus.FAIL,
					Severity.HIGH,
					"DISCLOSURE_TEXT_ABSENT",
					"The disclosure does not contain the configured disclosure identifier and phrase patterns.",
					List.of(chosen.event().eventId()),
					metadata);
		}
		return null;
	}

	private static boolean matches(AdmittedCallEvent event, ActionRef action) {
		String correlation = EvidenceSupport.text(event.event(), "correlationId");
		if (correlation == null) {
			return false;
		}
		return correlation.equals(action.actionId().toString())
				|| (action.correlationId() != null && correlation.equals(action.correlationId()));
	}

	private static List<UUID> evidence(List<AdmittedCallEvent> disclosures, ActionRef action) {
		List<UUID> ids = new ArrayList<>(action.evidence());
		disclosures.forEach(event -> ids.add(event.event().eventId()));
		return List.copyOf(ids);
	}

	private static List<ActionRef> actions(VerificationContext context) {
		Map<UUID, ActionRef> actions = new LinkedHashMap<>();
		for (AdmittedCallEvent admitted : context.timeline()) {
			EventType type = admitted.event().eventType();
			if (type != EventType.TOOL_REQUESTED && type != EventType.TOOL_EXECUTED) {
				continue;
			}
			UUID actionId = EvidenceSupport.uuid(admitted.event(), "actionId");
			String toolName = EvidenceSupport.text(admitted.event(), "toolName");
			if (actionId == null || toolName == null) {
				continue;
			}
			actions.merge(
					actionId,
					new ActionRef(actionId, toolName, admitted.event().sequenceNumber(), EvidenceSupport.text(admitted.event(), "correlationId"), List.of(admitted.event().eventId())),
					ActionRef::earlier);
		}
		for (StoredExecution execution : context.executions()) {
			if (execution.state() == ExecutionState.DENIED) {
				continue;
			}
			long sequence = execution.evidenceEventId() == null
					? -1
					: context.findEvent(execution.evidenceEventId()).map(event -> event.event().sequenceNumber()).orElse(-1L);
			actions.merge(
					execution.actionId(),
					new ActionRef(execution.actionId(), execution.toolName(), sequence, null, execution.evidenceEventId() == null ? List.of() : List.of(execution.evidenceEventId())),
					ActionRef::earlier);
		}
		return List.copyOf(actions.values());
	}

	private record ActionRef(UUID actionId, String toolName, long sequence, String correlationId, List<UUID> evidence) {

		private ActionRef earlier(ActionRef other) {
			long chosen = sequence < 0 ? other.sequence : other.sequence < 0 ? sequence : Math.min(sequence, other.sequence);
			String correlation = correlationId != null ? correlationId : other.correlationId;
			List<UUID> ids = new ArrayList<>(evidence);
			other.evidence.forEach(id -> {
				if (!ids.contains(id)) {
					ids.add(id);
				}
			});
			return new ActionRef(actionId, toolName, chosen, correlation, List.copyOf(ids));
		}

	}

}
