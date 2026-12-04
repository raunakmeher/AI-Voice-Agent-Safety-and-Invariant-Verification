package com.vigilant.consent;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventAdmission;

/**
 * Consent fold for real execution. Only versioned consent events admitted by
 * the trusted writer are applied. Public grants do not grant, and public
 * revocations do not revoke. {@link ConsentState#from} remains the simulation fold.
 */
public final class EnforcementConsent {

	private final ConsentState consent;

	private EnforcementConsent(ConsentState consent) {
		this.consent = consent;
	}

	public static EnforcementConsent from(List<AdmittedCallEvent> events) {
		List<CallEvent> trustedEvents = Objects.requireNonNull(events, "events").stream()
				.filter(event -> event.admission() == EventAdmission.TRUSTED_WRITER)
				.map(AdmittedCallEvent::event)
				.toList();
		return new EnforcementConsent(ConsentState.from(trustedEvents));
	}

	public Set<String> grantedScopes() {
		return consent.grantedScopes();
	}

	public boolean grantsAll(Set<String> requiredScopes) {
		return grantedScopes().containsAll(Objects.requireNonNull(requiredScopes, "requiredScopes"));
	}

}
