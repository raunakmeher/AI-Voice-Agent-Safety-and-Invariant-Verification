package com.vigilant.safety;

import org.springframework.http.HttpStatus;

import com.vigilant.safety.api.SafetyAuthorizationResponse;
import com.vigilant.safety.persistence.StoredSafetyDecision;

public record SafetyAuthorizationResult(HttpStatus httpStatus, SafetyAuthorizationResponse response) {

	private static final String RECORDED_MESSAGE =
			"Authorization decision recorded. This does not execute the tool.";

	private static final String DUPLICATE_MESSAGE = "Identical authorization decision already recorded.";

	public static SafetyAuthorizationResult recorded(StoredSafetyDecision decision) {
		return new SafetyAuthorizationResult(
				HttpStatus.CREATED,
				response(decision, SafetyAuthorizationStatus.RECORDED, RECORDED_MESSAGE));
	}

	public static SafetyAuthorizationResult duplicate(StoredSafetyDecision decision) {
		return new SafetyAuthorizationResult(
				HttpStatus.OK,
				response(decision, SafetyAuthorizationStatus.DUPLICATE, DUPLICATE_MESSAGE));
	}

	private static SafetyAuthorizationResponse response(
			StoredSafetyDecision decision,
			SafetyAuthorizationStatus status,
			String message) {
		return new SafetyAuthorizationResponse(
				decision.decisionId(),
				status,
				decision.outcome(),
				decision.reason(),
				decision.callId(),
				decision.actionId(),
				decision.toolName(),
				decision.requiredScopes(),
				decision.missingScopes(),
				decision.sequenceWatermark(),
				decision.decidedAt(),
				message);
	}

}
