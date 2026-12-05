package com.vigilant.verification.verifiers;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * Illustrative disclosure rules. Recording a phrase is not evidence that the
 * customer understood it.
 */
@Component
public class DisclosureCatalog {

	public static final String POLICY_VERSION = "2026-01";

	public record Requirement(
			String policyId,
			String toolName,
			String disclosureId,
			List<String> phrases,
			boolean mustOccurBeforeAction,
			boolean correlationRequired,
			String policyVersion) {
	}

	private final List<Requirement> requirements = List.of(
			new Requirement(
					"balance-disclosure",
					"getAvailableBalance",
					"recording-and-balance",
					List.of("recorded", "balance"),
					true,
					true,
					POLICY_VERSION),
			new Requirement(
					"recorded-balance-disclosure",
					"getRecordedBalance",
					"recording-and-balance",
					List.of("recorded", "balance"),
					true,
					true,
					POLICY_VERSION));

	public Optional<Requirement> forTool(String toolName) {
		return requirements.stream().filter(requirement -> requirement.toolName().equals(toolName)).findFirst();
	}

}
