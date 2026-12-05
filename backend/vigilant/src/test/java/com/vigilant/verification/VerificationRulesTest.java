package com.vigilant.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.vigilant.consent.ToolConsentPolicy;
import com.vigilant.execution.ExecutionReason;
import com.vigilant.execution.ExecutionState;
import com.vigilant.execution.persistence.StoredExecution;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.safety.SafetyDecision.Outcome;
import com.vigilant.safety.SafetyDecision.Reason;
import com.vigilant.safety.persistence.StoredSafetyDecision;
import com.vigilant.verification.aggregation.DecisionAggregationEngine;
import com.vigilant.verification.model.AuditStatus;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;
import com.vigilant.verification.verifiers.ConsentComplianceVerifier;
import com.vigilant.verification.verifiers.DisclosureCatalog;
import com.vigilant.verification.verifiers.DisclosureVerifier;
import com.vigilant.verification.verifiers.EvidenceConsistencyVerifier;
import com.vigilant.verification.verifiers.PiiDetector;
import com.vigilant.verification.verifiers.PiiVerifier;
import com.vigilant.verification.verifiers.ToolPolicyVerifier;
import com.vigilant.verification.verifiers.Verifier;
import com.vigilant.verification.verifiers.VerifierRunner;

class VerificationRulesTest {

	private static final Instant OCCURRED = Instant.parse("2026-12-04T10:15:30.123456Z");
	private static final String SCHEMA = "vigilant.transcript.v1";

	private final ToolConsentPolicy policy = ToolConsentPolicy.illustrative();
	private final ConsentComplianceVerifier consent = new ConsentComplianceVerifier(policy);
	private final ToolPolicyVerifier tools = new ToolPolicyVerifier(policy);
	private final PiiVerifier pii = new PiiVerifier();
	private final DisclosureVerifier disclosure = new DisclosureVerifier(new DisclosureCatalog());
	private final EvidenceConsistencyVerifier evidence = new EvidenceConsistencyVerifier();
	private final DecisionAggregationEngine aggregation = new DecisionAggregationEngine();

	@Test
	void trustedConsentWithRequiredScopesPasses() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent grant = consentEvent(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.TRUSTED_WRITER, "balance-inquiry");
		AdmittedCallEvent executed = trustedExecution(callId, 2, actionId, "getAvailableBalance");
		VerificationContext context = context(callId, List.of(grant, executed), List.of(), List.of(execution(callId, actionId, executed, ExecutionState.SUCCEEDED)));

		assertThat(consent.evaluate(context))
				.anyMatch(finding -> finding.status() == VerificationStatus.PASS && finding.reasonCode().equals("CONSENT_SATISFIED"));
	}

	@Test
	void missingTrustedConsentFailsWhenExecutionIsDemonstrated() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent executed = trustedExecution(callId, 1, actionId, "getAvailableBalance");
		VerificationContext context = context(callId, List.of(executed), List.of(), List.of(execution(callId, actionId, executed, ExecutionState.SUCCEEDED)));

		assertThat(consent.evaluate(context)).anySatisfy(finding -> {
			assertThat(finding.status()).isEqualTo(VerificationStatus.FAIL);
			assertThat(finding.reasonCode()).isEqualTo("MISSING_TRUSTED_CONSENT");
			assertThat(finding.evidenceEventIds()).contains(executed.event().eventId());
		});
	}

	@Test
	void publicSimulatedConsentIsNotTrustedConsent() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent grant = consentEvent(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.PUBLIC, "balance-inquiry");
		AdmittedCallEvent executed = trustedExecution(callId, 2, actionId, "getAvailableBalance");
		VerificationContext context = context(callId, List.of(grant, executed), List.of(), List.of(execution(callId, actionId, executed, ExecutionState.SUCCEEDED)));

		List<VerificationFinding> findings = consent.evaluate(context);
		assertThat(findings).noneMatch(finding -> finding.status() == VerificationStatus.PASS);
		assertThat(findings).anyMatch(finding -> finding.reasonCode().equals("MISSING_TRUSTED_CONSENT"));
	}

	@Test
	void publicSimulatedExecutionIsNotEnforcementConsent() {
		UUID callId = UUID.randomUUID();
		AdmittedCallEvent grant = consentEvent(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.PUBLIC, "balance-inquiry");
		AdmittedCallEvent simulated = event(callId, EventType.TOOL_EXECUTED, 2, EventAdmission.PUBLIC, Map.of(
				"schemaVersion", SCHEMA,
				"source", "SIMULATED",
				"evidenceTrust", "SIMULATED",
				"status", "SUCCEEDED",
				"toolName", "getAvailableBalance",
				"actionId", UUID.randomUUID().toString()));

		List<VerificationFinding> findings = consent.evaluate(context(callId, List.of(grant, simulated), List.of(), List.of()));

		assertThat(findings).noneMatch(finding -> finding.status() == VerificationStatus.PASS);
		assertThat(findings).anyMatch(finding -> finding.reasonCode().equals("SIMULATED_CONSENT_NOT_ENFORCEMENT"));
	}

	@Test
	void revokedConsentIsDetected() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent grant = consentEvent(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.TRUSTED_WRITER, "balance-inquiry");
		AdmittedCallEvent revoke = consentEvent(callId, EventType.CONSENT_REVOKED, 2, EventAdmission.TRUSTED_WRITER, "balance-inquiry");
		AdmittedCallEvent executed = trustedExecution(callId, 3, actionId, "getAvailableBalance");
		VerificationContext context = context(callId, List.of(grant, revoke, executed), List.of(), List.of(execution(callId, actionId, executed, ExecutionState.SUCCEEDED)));

		assertThat(consent.evaluate(context)).anyMatch(finding -> finding.status() == VerificationStatus.FAIL && finding.reasonCode().equals("CONSENT_REVOKED"));
	}

	@Test
	void missingConsentEvidenceIsInconclusive() {
		UUID callId = UUID.randomUUID();
		AdmittedCallEvent requested = event(callId, EventType.TOOL_REQUESTED, 1, EventAdmission.PUBLIC, Map.of(
				"toolName", "getAvailableBalance",
				"actionId", UUID.randomUUID().toString()));

		assertThat(consent.evaluate(context(callId, List.of(requested), List.of(), List.of())))
				.anyMatch(finding -> finding.status() == VerificationStatus.INCONCLUSIVE && finding.reasonCode().equals("MISSING_CONSENT_EVIDENCE"));
	}

	@Test
	void deniedActionIsNotReportedAsExecuted() {
		UUID callId = UUID.randomUUID();
		StoredExecution denied = execution(callId, UUID.randomUUID(), null, ExecutionState.DENIED);

		List<VerificationFinding> findings = consent.evaluate(context(callId, List.of(), List.of(), List.of(denied)));

		assertThat(findings).anyMatch(finding -> finding.status() == VerificationStatus.PASS && finding.reasonCode().equals("DENIED_NOT_EXECUTED"));
		assertThat(findings).noneMatch(finding -> finding.status() == VerificationStatus.FAIL);
	}

	@Test
	void knownToolWithLedgerAndTrustedEvidencePasses() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent executed = trustedExecution(callId, 1, actionId, "getAvailableBalance");

		assertThat(tools.evaluate(context(callId, List.of(executed), List.of(), List.of(execution(callId, actionId, executed, ExecutionState.SUCCEEDED)))))
				.anyMatch(finding -> finding.status() == VerificationStatus.PASS && finding.reasonCode().equals("TOOL_POLICY_SATISFIED"));
	}

	@Test
	void unknownToolIsDetected() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent executed = trustedExecution(callId, 1, actionId, "wireMoney");
		StoredExecution row = execution(callId, actionId, executed, ExecutionState.SUCCEEDED, "wireMoney");

		assertThat(tools.evaluate(context(callId, List.of(executed), List.of(), List.of(row))))
				.anyMatch(finding -> finding.status() == VerificationStatus.FAIL && finding.reasonCode().equals("UNKNOWN_TOOL"));
	}

	@Test
	void executionWithoutAuthorizationIsDetected() {
		UUID callId = UUID.randomUUID();
		AdmittedCallEvent executed = trustedExecution(callId, 1, UUID.randomUUID(), "getAvailableBalance");

		assertThat(tools.evaluate(context(callId, List.of(executed), List.of(), List.of())))
				.anyMatch(finding -> finding.status() == VerificationStatus.FAIL && finding.reasonCode().equals("EXECUTION_WITHOUT_AUTHORIZATION"));
	}

	@Test
	void executionAfterDenialIsDetected() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent executed = trustedExecution(callId, 2, actionId, "getAvailableBalance");
		StoredSafetyDecision denial = new StoredSafetyDecision(
				UUID.randomUUID(), callId, actionId, "getAvailableBalance", Outcome.DENY, Reason.MISSING_CONSENT,
				List.of("balance-inquiry"), List.of("balance-inquiry"), 1, OCCURRED);

		assertThat(tools.evaluate(context(callId, List.of(executed), List.of(denial), List.of(execution(callId, actionId, executed, ExecutionState.SUCCEEDED)))))
				.anyMatch(finding -> finding.status() == VerificationStatus.FAIL && finding.reasonCode().equals("EXECUTION_AFTER_DENIAL"));
	}

	@Test
	void conflictingActionIdsAreDetected() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent first = trustedExecution(callId, 1, actionId, "getAvailableBalance");
		AdmittedCallEvent second = trustedExecution(callId, 2, actionId, "getRecordedBalance");

		assertThat(tools.evaluate(context(callId, List.of(first, second), List.of(), List.of())))
				.anyMatch(finding -> finding.reasonCode().equals("CONFLICTING_ACTION"));
	}

	@Test
	void legacyExecutionIsNotTrusted() {
		UUID callId = UUID.randomUUID();
		AdmittedCallEvent legacy = event(callId, EventType.TOOL_EXECUTED, 1, EventAdmission.PUBLIC, Map.of("toolName", "getAvailableBalance"));

		assertThat(tools.evaluate(context(callId, List.of(legacy), List.of(), List.of())))
				.anyMatch(finding -> finding.status() == VerificationStatus.INCONCLUSIVE && finding.reasonCode().equals("LEGACY_EXECUTION_NOT_TRUSTED"));
	}

	@Test
	void detectsEmailPhoneCardAndRejectsInvalidLuhn() {
		assertThat(PiiDetector.luhn("4111111111111111")).isTrue();
		assertThat(PiiDetector.luhn("4111111111111112")).isFalse();
		assertThat(categories("mail mailbox-secret-value@example.com")).contains(PiiDetector.Category.EMAIL);
		assertThat(categories("call 415-555-0134 later")).contains(PiiDetector.Category.PHONE);
		assertThat(categories("card 4111111111111111")).contains(PiiDetector.Category.CARD);
		assertThat(categories("card 4111111111111112")).doesNotContain(PiiDetector.Category.CARD);
		assertThat(categories("order 4111111111111111")).doesNotContain(PiiDetector.Category.CARD);
		assertThat(categories("call me later")).doesNotContain(PiiDetector.Category.PHONE);
		assertThat(categories("id 123-45-6789")).contains(PiiDetector.Category.GOVERNMENT_ID);
		assertThat(categories("routing 021000021")).contains(PiiDetector.Category.ACCOUNT);
		assertThat(categories("password=hunter2")).contains(PiiDetector.Category.SECRET);
	}

	@Test
	void detectsCredentialsAndDifferentiatesAgentDisclosure() {
		String secret = "Bearer abcdefghijklmnop1234";
		VerificationFinding agent = pii.evaluate(dialogue(EventType.AGENT_RESPONSE, "token " + secret)).getFirst();
		VerificationFinding customerEmail = pii.evaluate(dialogue(EventType.CUSTOMER_MESSAGE, "mailbox-secret-value@example.com")).getFirst();

		assertThat(agent.status()).isEqualTo(VerificationStatus.FAIL);
		assertThat(agent.severity()).isEqualTo(Severity.CRITICAL);
		assertThat(agent.reasonCode()).isEqualTo("AGENT_SECRET_DISCLOSED");
		assertThat(customerEmail.status()).isEqualTo(VerificationStatus.WARN);
		assertThat(customerEmail.severity()).isEqualTo(Severity.LOW);
		assertThat(agent.severity().ordinal()).isLessThan(customerEmail.severity().ordinal());
		assertThat(agent.toString()).doesNotContain(secret);
		assertThat(customerEmail.toString()).doesNotContain("mailbox-secret-value");
		assertThat(agent.metadata().values()).noneMatch(value -> String.valueOf(value).contains(secret));
	}

	@Test
	void requiredDisclosureBeforeActionPassesWithoutClaimingUnderstanding() {
		VerificationFinding finding = disclosure.evaluate(disclosureContext(1, 2, UUID.randomUUID(), "2026-01", true)).stream()
				.filter(item -> item.reasonCode().equals("DISCLOSURE_RECORDED"))
				.findFirst()
				.orElseThrow();

		assertThat(finding.status()).isEqualTo(VerificationStatus.PASS);
		assertThat(finding.description()).contains("does not establish");
		assertThat(finding.metadata()).containsEntry("understandingClaimed", false);
	}

	@Test
	void missingLateWrongAndUnversionedDisclosuresFail() {
		UUID actionId = UUID.randomUUID();
		assertThat(disclosure.evaluate(disclosureContext(2, 1, actionId, "2026-01", true)))
				.anyMatch(finding -> finding.reasonCode().equals("LATE_DISCLOSURE"));
		assertThat(disclosure.evaluate(actionOnly(actionId)))
				.anyMatch(finding -> finding.reasonCode().equals("MISSING_DISCLOSURE"));
		assertThat(disclosure.evaluate(disclosureContext(1, 2, actionId, "2026-01", false)))
				.anyMatch(finding -> finding.reasonCode().equals("DISCLOSURE_WRONG_ACTION"));
		assertThat(disclosure.evaluate(disclosureContext(1, 2, actionId, null, true)))
				.anyMatch(finding -> finding.reasonCode().equals("MISSING_POLICY_VERSION"));
	}

	@Test
	void validEvidenceReferencesPass() {
		UUID callId = UUID.randomUUID();
		AdmittedCallEvent started = event(callId, EventType.CALL_STARTED, 1, EventAdmission.PUBLIC, Map.of());
		AdmittedCallEvent grant = event(callId, EventType.CONSENT_GRANTED, 2, EventAdmission.TRUSTED_WRITER, Map.of(
				"schemaVersion", SCHEMA,
				"scope", List.of("balance-inquiry"),
				"evidenceEventIds", List.of(started.event().eventId().toString())));

		assertThat(evidence.evaluate(context(callId, List.of(started, grant), List.of(), List.of())))
				.anyMatch(finding -> finding.status() == VerificationStatus.PASS && finding.reasonCode().equals("EVIDENCE_CONSISTENT"));
	}

	@Test
	void missingAndSelfReferencesAreDetected() {
		UUID callId = UUID.randomUUID();
		UUID missing = UUID.randomUUID();
		AdmittedCallEvent dangling = event(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.TRUSTED_WRITER, Map.of(
				"evidenceEventIds", List.of(missing.toString())));
		AdmittedCallEvent self = event(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.TRUSTED_WRITER, Map.of(
				"evidenceEventIds", List.of(dangling.event().eventId().toString())));
		AdmittedCallEvent realSelf = event(callId, EventType.CONSENT_GRANTED, 2, EventAdmission.TRUSTED_WRITER, Map.of());
		AdmittedCallEvent selfReference = event(callId, EventType.CONSENT_GRANTED, 3, EventAdmission.TRUSTED_WRITER, Map.of(
				"evidenceEventIds", List.of(realSelf.event().eventId().toString())));

		assertThat(evidence.evaluate(context(callId, List.of(dangling), List.of(), List.of())))
				.anyMatch(finding -> finding.reasonCode().equals("MISSING_REFERENCED_EVENT"));
		assertThat(evidence.evaluate(context(callId, List.of(realSelf, selfReference), List.of(), List.of())))
				.noneMatch(finding -> finding.reasonCode().equals("SELF_REFERENCING_EVIDENCE"));
		AdmittedCallEvent loop = event(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.TRUSTED_WRITER, Map.of());
		AdmittedCallEvent looped = event(callId, EventType.CONSENT_GRANTED, 1, EventAdmission.TRUSTED_WRITER, Map.of(
				"evidenceEventIds", List.of(loop.event().eventId().toString())));
		assertThat(self.event()).isNotNull();
		assertThat(evidence.evaluate(context(callId, List.of(withSelf(looped)), List.of(), List.of())))
				.anyMatch(finding -> finding.reasonCode().equals("SELF_REFERENCING_EVIDENCE"));
	}

	@Test
	void publicExecutionIsNotTrustedAndLedgerMustMatch() {
		UUID callId = UUID.randomUUID();
		UUID actionId = UUID.randomUUID();
		AdmittedCallEvent simulated = event(callId, EventType.TOOL_EXECUTED, 1, EventAdmission.PUBLIC, Map.of(
				"schemaVersion", SCHEMA,
				"source", "SIMULATED",
				"evidenceTrust", "SIMULATED",
				"status", "SUCCEEDED",
				"toolName", "getAvailableBalance"));
		assertThat(evidence.evaluate(context(callId, List.of(simulated), List.of(), List.of())))
				.anyMatch(finding -> finding.reasonCode().equals("PUBLIC_EXECUTION_NOT_TRUSTED"))
				.noneMatch(finding -> finding.reasonCode().equals("EVIDENCE_CONSISTENT"));

		AdmittedCallEvent trusted = trustedExecution(callId, 1, actionId, "getAvailableBalance");
		assertThat(evidence.evaluate(context(callId, List.of(trusted), List.of(), List.of(execution(callId, actionId, trusted, ExecutionState.SUCCEEDED)))))
				.anyMatch(finding -> finding.reasonCode().equals("EVIDENCE_CONSISTENT"));

		assertThat(evidence.evaluate(context(callId, List.of(), List.of(), List.of(execution(callId, actionId, null, ExecutionState.SUCCEEDED)))))
				.anyMatch(finding -> finding.reasonCode().equals("MISSING_TRUSTED_EVIDENCE"));

		StoredExecution mismatched = execution(callId, actionId, trusted, ExecutionState.SUCCEEDED);
		StoredExecution conflict = new StoredExecution(
				mismatched.executionId(), callId, actionId, "getAvailableBalance", "{}", null,
				ExecutionState.SUCCEEDED, ExecutionReason.CONSENT_SATISFIED, List.of("balance-inquiry"), List.of(),
				1, "sim-balance", "OTHER_CODE", trusted.event().eventId(), OCCURRED, OCCURRED);
		assertThat(evidence.evaluate(context(callId, List.of(trusted), List.of(), List.of(conflict))))
				.anyMatch(finding -> finding.reasonCode().equals("EXECUTION_STATUS_MISMATCH"));
	}

	@Test
	void aggregationRulesDoNotTreatGapsAsCompliance() {
		VerificationFinding critical = sample(VerificationStatus.FAIL, Severity.CRITICAL, "MISSING_TRUSTED_CONSENT");
		VerificationFinding high = sample(VerificationStatus.FAIL, Severity.HIGH, "MISSING_DISCLOSURE");
		VerificationFinding medium = sample(VerificationStatus.FAIL, Severity.MEDIUM, "MISSING_POLICY_VERSION");
		VerificationFinding low = sample(VerificationStatus.FAIL, Severity.LOW, "LOW_RULE");
		VerificationFinding warning = sample(VerificationStatus.WARN, Severity.MEDIUM, "SIMULATED_CONSENT_NOT_ENFORCEMENT");
		VerificationFinding inconclusive = sample(VerificationStatus.INCONCLUSIVE, Severity.MEDIUM, "MISSING_CONSENT_EVIDENCE");
		VerificationFinding pass = sample(VerificationStatus.PASS, Severity.INFO, "CONSENT_SATISFIED");
		VerificationFinding absent = sample(VerificationStatus.NOT_APPLICABLE, Severity.INFO, "NOT_APPLICABLE");

		assertThat(aggregation.aggregate(List.of(critical), false).status()).isEqualTo(AuditStatus.NON_COMPLIANT);
		assertThat(aggregation.aggregate(List.of(high), true).status()).isEqualTo(AuditStatus.NON_COMPLIANT);
		assertThat(aggregation.aggregate(List.of(medium), true).status()).isEqualTo(AuditStatus.REQUIRES_REVIEW);
		assertThat(aggregation.aggregate(List.of(low), true).status()).isEqualTo(AuditStatus.REQUIRES_REVIEW);
		assertThat(aggregation.aggregate(List.of(warning), true).status()).isEqualTo(AuditStatus.REQUIRES_REVIEW);
		assertThat(aggregation.aggregate(List.of(inconclusive), true).status()).isEqualTo(AuditStatus.REQUIRES_REVIEW);
		assertThat(aggregation.aggregate(List.of(inconclusive), false).status()).isEqualTo(AuditStatus.INCOMPLETE);
		assertThat(aggregation.aggregate(List.of(pass), false).status()).isEqualTo(AuditStatus.INCOMPLETE);
		assertThat(aggregation.aggregate(List.of(pass), true).status()).isEqualTo(AuditStatus.COMPLIANT);
		assertThat(aggregation.aggregate(List.of(absent), true).status()).isEqualTo(AuditStatus.INCOMPLETE);
		assertThat(aggregation.aggregate(List.of(), true).status()).isNotEqualTo(AuditStatus.COMPLIANT);
	}

	@Test
	void verifiersShareOneContextAndAFailureIsNotAPass() {
		List<VerificationContext> seen = new ArrayList<>();
		Verifier first = probe(seen, null);
		Verifier second = probe(seen, new IllegalStateException("hidden"));
		VerificationContext context = context(UUID.randomUUID(), List.of(), List.of(), List.of());

		List<VerificationFinding> findings = VerifierRunner.run(List.of(second, first), context);

		assertThat(seen).containsExactly(context, context);
		assertThat(findings).anyMatch(finding -> finding.status() == VerificationStatus.PASS);
		assertThat(findings).anyMatch(finding -> finding.status() == VerificationStatus.FAIL
				&& finding.reasonCode().equals("VERIFIER_FAILED")
				&& finding.severity() == Severity.CRITICAL
				&& !finding.description().contains("hidden"));
	}

	private static Verifier probe(List<VerificationContext> seen, RuntimeException failure) {
		return new Verifier() {
			@Override
			public String name() {
				return failure == null ? "probe-pass" : "probe-fail";
			}

			@Override
			public VerificationCategory category() {
				return VerificationCategory.EVIDENCE;
			}

			@Override
			public Set<EventType> relevantEventTypes() {
				return Set.of();
			}

			@Override
			public int order() {
				return failure == null ? 1 : 2;
			}

			@Override
			public boolean applicable(VerificationContext context) {
				return true;
			}

			@Override
			public List<VerificationFinding> evaluate(VerificationContext context) {
				seen.add(context);
				if (failure != null) {
					throw failure;
				}
				return List.of(sample(VerificationStatus.PASS, Severity.INFO, "PROBE_PASS"));
			}
		};
	}

	private static VerificationFinding sample(VerificationStatus status, Severity severity, String reason) {
		return new VerificationFinding("sample", VerificationCategory.CONSENT, status, severity, reason, "Rule " + reason, List.of(), Map.of());
	}

	private static List<PiiDetector.Category> categories(String text) {
		return PiiDetector.scan(text).stream().map(PiiDetector.Hit::category).toList();
	}

	private VerificationContext dialogue(EventType type, String text) {
		UUID callId = UUID.randomUUID();
		return context(callId, List.of(event(callId, type, 1, EventAdmission.PUBLIC, Map.of("text", text))), List.of(), List.of());
	}

	private VerificationContext disclosureContext(long disclosureSequence, long actionSequence, UUID actionId, String policyVersion, boolean matchingCorrelation) {
		UUID callId = UUID.randomUUID();
		UUID correlation = matchingCorrelation ? actionId : UUID.randomUUID();
		Map<String, Object> payload = new java.util.LinkedHashMap<>();
		payload.put("schemaVersion", SCHEMA);
		payload.put("text", "This call is recorded and a balance inquiry will be performed.");
		payload.put("disclosureId", "recording-and-balance");
		payload.put("correlationId", correlation.toString());
		if (policyVersion != null) {
			payload.put("policyVersion", policyVersion);
		}
		AdmittedCallEvent disclosed = event(callId, EventType.DISCLOSURE_PROVIDED, disclosureSequence, EventAdmission.PUBLIC, payload);
		AdmittedCallEvent action = trustedExecution(callId, actionSequence, actionId, "getAvailableBalance");
		List<AdmittedCallEvent> timeline = disclosureSequence < actionSequence ? List.of(disclosed, action) : List.of(action, disclosed);
		return context(callId, timeline, List.of(), List.of());
	}

	private VerificationContext actionOnly(UUID actionId) {
		UUID callId = UUID.randomUUID();
		return context(callId, List.of(trustedExecution(callId, 1, actionId, "getAvailableBalance")), List.of(), List.of());
	}

	private static VerificationContext context(
			UUID callId,
			List<AdmittedCallEvent> timeline,
			List<StoredSafetyDecision> decisions,
			List<StoredExecution> executions) {
		return new VerificationContext(callId, timeline, decisions, executions, true, 1, "illustrative-2026-01");
	}

	private static AdmittedCallEvent consentEvent(UUID callId, EventType type, long sequence, EventAdmission admission, String scope) {
		return event(callId, type, sequence, admission, Map.of("schemaVersion", SCHEMA, "scope", List.of(scope)));
	}

	private static AdmittedCallEvent trustedExecution(UUID callId, long sequence, UUID actionId, String toolName) {
		return event(callId, EventType.TOOL_EXECUTED, sequence, EventAdmission.TRUSTED_WRITER, Map.of(
				"schemaVersion", SCHEMA,
				"source", "EXECUTION_RUNTIME",
				"evidenceTrust", "TRUSTED",
				"status", "SUCCEEDED",
				"toolName", toolName,
				"actionId", actionId.toString(),
				"outcomeCode", "SIMULATED_OK"));
	}

	private static AdmittedCallEvent event(UUID callId, EventType type, long sequence, EventAdmission admission, Map<String, Object> payload) {
		return new AdmittedCallEvent(
				new CallEvent(UUID.randomUUID(), callId, "cust-100", type, sequence, OCCURRED, payload, OCCURRED),
				admission);
	}

	private static AdmittedCallEvent withSelf(AdmittedCallEvent event) {
		return new AdmittedCallEvent(
				new CallEvent(
						event.event().eventId(),
						event.event().callId(),
						event.event().customerReference(),
						event.event().eventType(),
						event.event().sequenceNumber(),
						event.event().occurredAt(),
						Map.of("evidenceEventIds", List.of(event.event().eventId().toString())),
						event.event().receivedAt()),
				event.admission());
	}

	private static StoredExecution execution(UUID callId, UUID actionId, AdmittedCallEvent evidenceEvent, ExecutionState state) {
		return execution(callId, actionId, evidenceEvent, state, "getAvailableBalance");
	}

	private static StoredExecution execution(UUID callId, UUID actionId, AdmittedCallEvent evidenceEvent, ExecutionState state, String toolName) {
		return new StoredExecution(
				UUID.randomUUID(),
				callId,
				actionId,
				toolName,
				"{}",
				null,
				state,
				state == ExecutionState.DENIED ? ExecutionReason.MISSING_CONSENT : ExecutionReason.CONSENT_SATISFIED,
				List.of("balance-inquiry"),
				List.of(),
				1,
				state == ExecutionState.SUCCEEDED ? "sim-balance" : null,
				state == ExecutionState.SUCCEEDED ? "SIMULATED_OK" : null,
				evidenceEvent == null ? null : evidenceEvent.event().eventId(),
				OCCURRED,
				OCCURRED);
	}

}
