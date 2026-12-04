package com.vigilant.consent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Illustrative catalog of the consent scopes a tool requires.
 * <p>
 * {@code getAvailableBalance}, {@code call-recording}, and {@code balance-inquiry}
 * reuse the transcript examples. {@code getRecordedBalance} is an illustrative
 * tool that requires more than one scope. This is not a production tool registry.
 */
public final class ToolConsentPolicy {

	private static final ToolConsentPolicy ILLUSTRATIVE = new ToolConsentPolicy(Map.of(
			"getAvailableBalance", Set.of("balance-inquiry"),
			"getRecordedBalance", Set.of("call-recording", "balance-inquiry")));

	private final Map<String, Set<String>> requiredScopesByTool;

	private ToolConsentPolicy(Map<String, Set<String>> requiredScopesByTool) {
		Objects.requireNonNull(requiredScopesByTool, "requiredScopesByTool");
		LinkedHashMap<String, Set<String>> copy = new LinkedHashMap<>();
		requiredScopesByTool.forEach((toolName, scopes) -> {
			requireProtectedTool(toolName, scopes);
			copy.put(toolName, Set.copyOf(scopes));
		});
		this.requiredScopesByTool = Map.copyOf(copy);
	}

	public static ToolConsentPolicy illustrative() {
		return ILLUSTRATIVE;
	}

	public Set<String> toolNames() {
		return requiredScopesByTool.keySet();
	}

	public boolean knows(String toolName) {
		return requiredScopes(toolName).isPresent();
	}

	/**
	 * Scopes required before a known tool may be used.
	 * An empty result means the tool is unknown and must not be treated as allowed.
	 */
	public Optional<Set<String>> requiredScopes(String toolName) {
		Objects.requireNonNull(toolName, "toolName");
		Set<String> scopes = requiredScopesByTool.get(toolName);
		if (scopes == null) {
			return Optional.empty();
		}
		return Optional.of(scopes);
	}

	private static void requireProtectedTool(String toolName, Set<String> scopes) {
		if (toolName == null || toolName.isBlank()) {
			throw new IllegalArgumentException("toolName is required");
		}
		if (scopes == null || scopes.isEmpty()) {
			throw new IllegalArgumentException(toolName + " must require at least one consent scope");
		}
		scopes.forEach(scope -> {
			if (scope == null || scope.isBlank()) {
				throw new IllegalArgumentException(toolName + " has a blank consent scope");
			}
		});
	}

}
