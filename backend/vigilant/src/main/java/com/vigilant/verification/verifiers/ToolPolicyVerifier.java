package com.vigilant.verification.verifiers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.vigilant.consent.ToolConsentPolicy;
import com.vigilant.execution.ExecutionState;
import com.vigilant.execution.persistence.StoredExecution;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.safety.SafetyDecision.Outcome;
import com.vigilant.safety.persistence.StoredSafetyDecision;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;

@Component
public class ToolPolicyVerifier implements Verifier {

	static final String NAME = "tool-policy";

	private final ToolConsentPolicy policy;

	public ToolPolicyVerifier(ToolConsentPolicy policy) {
		this.policy = policy;
	}

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public VerificationCategory category() {
		return VerificationCategory.TOOL_POLICY;
	}

	@Override
	public Set<EventType> relevantEventTypes() {
		return Set.of(EventType.TOOL_REQUESTED, EventType.TOOL_EXECUTED);
	}

	@Override
	public int order() {
		return 2;
	}

	@Override
	public boolean applicable(VerificationContext context) {
		return context.hasEvent(EventType.TOOL_REQUESTED)
				|| context.hasEvent(EventType.TOOL_EXECUTED)
				|| !context.executions().isEmpty()
				|| !context.decisions().isEmpty();
	}

	@Override
	public List<VerificationFinding> evaluate(VerificationContext context) {
		List<VerificationFinding> findings = new ArrayList<>();
		Map<UUID, Set<String>> toolsByAction = toolsByAction(context);
		for (Map.Entry<UUID, Set<String>> entry : toolsByAction.entrySet()) {
			if (entry.getValue().size() > 1) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.HIGH,
						"CONFLICTING_ACTION",
						"One action identifier is associated with more than one tool.",
						List.of(),
						Map.of("actionId", entry.getKey().toString())));
			}
		}
		for (AdmittedCallEvent admitted : context.timeline()) {
			if (EvidenceSupport.legacyExecution(admitted)) {
				findings.add(finding(
						VerificationStatus.INCONCLUSIVE,
						Severity.MEDIUM,
						"LEGACY_EXECUTION_NOT_TRUSTED",
						"An unversioned tool event cannot establish a trusted execution.",
						List.of(admitted.event().eventId()),
						Map.of()));
			}
			else if (EvidenceSupport.publicExecution(admitted)) {
				findings.add(finding(
						VerificationStatus.WARN,
						Severity.MEDIUM,
						"PUBLIC_EXECUTION_NOT_AUTHORITATIVE",
						"A public tool event is not proof that a tool was authorized or executed.",
						List.of(admitted.event().eventId()),
						Map.of()));
			}
		}
		Set<String> unknownExecuted = new LinkedHashSet<>();
		Set<String> unknownSeen = new LinkedHashSet<>();
		observeTools(context, unknownExecuted, unknownSeen);
		for (String toolName : unknownExecuted) {
			findings.add(finding(
					VerificationStatus.FAIL,
					Severity.HIGH,
					"UNKNOWN_TOOL",
					"A tool that is not in the server policy was executed or attempted.",
					List.of(),
					Map.of("toolName", toolName)));
		}
		for (String toolName : unknownSeen) {
			if (unknownExecuted.contains(toolName)) {
				continue;
			}
			findings.add(finding(
					VerificationStatus.WARN,
					Severity.MEDIUM,
					"UNKNOWN_TOOL",
					"A tool that is not in the server policy was requested or denied. No execution was recorded.",
					List.of(),
					Map.of("toolName", toolName)));
		}
		for (AdmittedCallEvent admitted : context.timeline()) {
			if (!EvidenceSupport.trustedSucceeded(admitted)) {
				continue;
			}
			UUID eventId = admitted.event().eventId();
			boolean authorized = context.executions().stream().anyMatch(execution -> eventId.equals(execution.evidenceEventId())
					&& (execution.state() == ExecutionState.SUCCEEDED || execution.state() == ExecutionState.FAILED));
			if (!authorized) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.CRITICAL,
						"EXECUTION_WITHOUT_AUTHORIZATION",
						"A trusted execution event has no matching successful execution record.",
						List.of(eventId),
						EvidenceSupport.toolMeta(EvidenceSupport.text(admitted.event(), "toolName"), EvidenceSupport.uuid(admitted.event(), "actionId"))));
			}
		}
		for (StoredExecution execution : context.executions()) {
			if (execution.state() != ExecutionState.SUCCEEDED) {
				continue;
			}
			boolean denied = context.decisions().stream().anyMatch(decision -> decision.actionId().equals(execution.actionId())
					&& decision.outcome() == Outcome.DENY);
			if (denied) {
				findings.add(finding(
						VerificationStatus.FAIL,
						Severity.CRITICAL,
						"EXECUTION_AFTER_DENIAL",
						"The execution ledger records success after a deny decision for the same action.",
						ids(execution.evidenceEventId()),
						EvidenceSupport.toolMeta(execution.toolName(), execution.actionId())));
			}
		}
		if (findings.stream().noneMatch(item -> item.status() == VerificationStatus.FAIL
				|| item.status() == VerificationStatus.WARN
				|| item.status() == VerificationStatus.INCONCLUSIVE)) {
			findings.add(finding(
					VerificationStatus.PASS,
					Severity.INFO,
					"TOOL_POLICY_SATISFIED",
					"Tool activity matches the server policy and the execution ledger.",
					List.of(),
					Map.of()));
		}
		return List.copyOf(findings);
	}

	private void observeTools(VerificationContext context, Set<String> executed, Set<String> seen) {
		for (StoredExecution execution : context.executions()) {
			if (policy.knows(execution.toolName())) {
				continue;
			}
			if (execution.state() == ExecutionState.DENIED) {
				seen.add(execution.toolName());
			}
			else {
				executed.add(execution.toolName());
			}
		}
		for (StoredSafetyDecision decision : context.decisions()) {
			if (!policy.knows(decision.toolName()) && decision.outcome() == Outcome.DENY) {
				seen.add(decision.toolName());
			}
		}
		for (AdmittedCallEvent admitted : context.timeline()) {
			EventType type = admitted.event().eventType();
			if (type != EventType.TOOL_REQUESTED && type != EventType.TOOL_EXECUTED) {
				continue;
			}
			String toolName = EvidenceSupport.text(admitted.event(), "toolName");
			if (toolName == null || policy.knows(toolName)) {
				continue;
			}
			if (EvidenceSupport.trustedSucceeded(admitted)) {
				executed.add(toolName);
			}
			else {
				seen.add(toolName);
			}
		}
	}

	private static Map<UUID, Set<String>> toolsByAction(VerificationContext context) {
		Map<UUID, Set<String>> tools = new LinkedHashMap<>();
		for (AdmittedCallEvent admitted : context.timeline()) {
			EventType type = admitted.event().eventType();
			if (type != EventType.TOOL_REQUESTED && type != EventType.TOOL_EXECUTED) {
				continue;
			}
			addTool(tools, EvidenceSupport.uuid(admitted.event(), "actionId"), EvidenceSupport.text(admitted.event(), "toolName"));
		}
		for (StoredExecution execution : context.executions()) {
			addTool(tools, execution.actionId(), execution.toolName());
		}
		for (StoredSafetyDecision decision : context.decisions()) {
			addTool(tools, decision.actionId(), decision.toolName());
		}
		return tools;
	}

	private static void addTool(Map<UUID, Set<String>> tools, UUID actionId, String toolName) {
		if (actionId == null || toolName == null) {
			return;
		}
		tools.computeIfAbsent(actionId, ignored -> new LinkedHashSet<>()).add(toolName);
	}

	private static List<UUID> ids(UUID eventId) {
		return eventId == null ? List.of() : List.of(eventId);
	}

}
