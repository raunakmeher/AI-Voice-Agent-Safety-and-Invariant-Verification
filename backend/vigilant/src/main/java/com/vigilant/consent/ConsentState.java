package com.vigilant.consent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;

public final class ConsentState {

	private final Set<String> grantedScopes;

	private ConsentState(Set<String> grantedScopes) {
		this.grantedScopes = Set.copyOf(grantedScopes);
	}

	public static ConsentState from(List<CallEvent> events) {
		LinkedHashSet<String> granted = new LinkedHashSet<>();
		Objects.requireNonNull(events).stream()
				.sorted(Comparator.comparingLong(CallEvent::sequenceNumber))
				.forEach(event -> apply(granted, event));
		return new ConsentState(granted);
	}

	public Set<String> grantedScopes() {
		return grantedScopes;
	}

	private static void apply(Set<String> granted, CallEvent event) {
		if (event.eventType() != EventType.CONSENT_GRANTED && event.eventType() != EventType.CONSENT_REVOKED) {
			return;
		}
		List<String> scopes = profileScopes(event.payload());
		if (scopes == null) {
			return;
		}
		if (event.eventType() == EventType.CONSENT_GRANTED) {
			granted.addAll(scopes);
		}
		else {
			scopes.forEach(granted::remove);
		}
	}

	private static List<String> profileScopes(Map<String, Object> payload) {
		if (!TranscriptProfileValidator.SCHEMA_VERSION.equals(payload.get("schemaVersion"))) {
			return null;
		}
		Object scope = payload.get("scope");
		if (!(scope instanceof List<?> values)) {
			return null;
		}
		List<String> scopes = new ArrayList<>();
		for (Object value : values) {
			if (value instanceof String text) {
				scopes.add(text);
			}
		}
		return scopes;
	}

}
