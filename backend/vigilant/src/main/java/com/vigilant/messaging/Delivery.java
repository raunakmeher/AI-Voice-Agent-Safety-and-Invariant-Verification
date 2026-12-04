package com.vigilant.messaging;

import java.util.UUID;

public record Delivery(Kind kind, UUID callId, String category, int attempts) {

	public enum Kind {
		COMPLETED,
		DUPLICATE,
		DEFERRED,
		DLQ,
		RETRY
	}

	public static Delivery of(Kind kind, UUID callId) {
		return new Delivery(kind, callId, null, 0);
	}

	public static Delivery dlq(UUID callId, String category, int attempts) {
		return new Delivery(Kind.DLQ, callId, category, attempts);
	}

}
