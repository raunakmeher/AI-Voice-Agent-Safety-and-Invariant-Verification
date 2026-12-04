package com.vigilant.safety;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.vigilant.consent.ConsentState;
import com.vigilant.consent.ToolConsentPolicy;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.safety.SafetyDecision.Outcome;
import com.vigilant.safety.SafetyDecision.Reason;

/**
 * Authorizes a tool against the consent already recorded for a call.
 * This service only reads the call timeline. It does not execute tools and it
 * does not insert, update, or delete call events.
 */
@Service
public class SafetyGateService {

	private final CallEventRepository callEventRepository;
	private final ToolConsentPolicy toolConsentPolicy;

	public SafetyGateService(CallEventRepository callEventRepository, ToolConsentPolicy toolConsentPolicy) {
		this.callEventRepository = callEventRepository;
		this.toolConsentPolicy = toolConsentPolicy;
	}

	public SafetyDecision authorize(UUID callId, UUID actionId, String toolName) {
		Objects.requireNonNull(callId, "callId");
		Objects.requireNonNull(actionId, "actionId");
		Objects.requireNonNull(toolName, "toolName");

		List<CallEvent> events = callEventRepository.findByCallIdOrderBySequenceNumber(callId);
		long sequenceWatermark = sequenceWatermark(events);
		Optional<Set<String>> required = toolConsentPolicy.requiredScopes(toolName);
		if (required.isEmpty()) {
			return decision(Outcome.DENY, Reason.UNKNOWN_TOOL, callId, actionId, toolName,
					Set.of(), Set.of(), sequenceWatermark);
		}

		Set<String> requiredScopes = required.get();
		Set<String> grantedScopes = ConsentState.from(events).grantedScopes();
		LinkedHashSet<String> missingScopes = new LinkedHashSet<>();
		for (String scope : requiredScopes) {
			if (!grantedScopes.contains(scope)) {
				missingScopes.add(scope);
			}
		}
		if (missingScopes.isEmpty()) {
			return decision(Outcome.ALLOW, Reason.CONSENT_SATISFIED, callId, actionId, toolName,
					requiredScopes, Set.of(), sequenceWatermark);
		}
		return decision(Outcome.DENY, Reason.MISSING_CONSENT, callId, actionId, toolName,
				requiredScopes, missingScopes, sequenceWatermark);
	}

	/**
	 * Highest sequence number on the loaded timeline. An empty timeline is {@code 0}.
	 */
	private static long sequenceWatermark(List<CallEvent> events) {
		long watermark = 0;
		for (CallEvent event : events) {
			watermark = Math.max(watermark, event.sequenceNumber());
		}
		return watermark;
	}

	private static SafetyDecision decision(
			Outcome outcome,
			Reason reason,
			UUID callId,
			UUID actionId,
			String toolName,
			Set<String> requiredScopes,
			Set<String> missingScopes,
			long sequenceWatermark) {
		return new SafetyDecision(
				outcome,
				reason,
				callId,
				actionId,
				toolName,
				requiredScopes,
				missingScopes,
				sequenceWatermark);
	}

}
