package com.vigilant.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

class ToolConsentPolicyTest {

	private final ToolConsentPolicy policy = ToolConsentPolicy.illustrative();

	@Test
	void knownToolRequiresItsScope() {
		Optional<Set<String>> scopes = policy.requiredScopes("getAvailableBalance");

		assertThat(policy.knows("getAvailableBalance")).isTrue();
		assertThat(scopes).isPresent();
		assertThat(scopes.orElseThrow()).containsExactly("balance-inquiry");
	}

	@Test
	void knownToolCanRequireMultipleScopes() {
		Set<String> scopes = policy.requiredScopes("getRecordedBalance").orElseThrow();

		assertThat(policy.knows("getRecordedBalance")).isTrue();
		assertThat(scopes).containsExactlyInAnyOrder("call-recording", "balance-inquiry");
	}

	@Test
	void unknownToolIsNotAKnownProtectedTool() {
		assertThat(policy.knows("wireFunds")).isFalse();
		assertThat(policy.requiredScopes("wireFunds")).isEmpty();
	}

	@Test
	void returnedScopesCannotBeChanged() {
		Set<String> scopes = policy.requiredScopes("getRecordedBalance").orElseThrow();

		assertThatThrownBy(() -> scopes.add("account-access"))
				.isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> scopes.remove("balance-inquiry"))
				.isInstanceOf(UnsupportedOperationException.class);
		assertThat(policy.requiredScopes("getRecordedBalance").orElseThrow())
				.containsExactlyInAnyOrder("call-recording", "balance-inquiry");
		assertThat(policy.requiredScopes("getAvailableBalance").orElseThrow())
				.containsExactly("balance-inquiry");
	}

}
