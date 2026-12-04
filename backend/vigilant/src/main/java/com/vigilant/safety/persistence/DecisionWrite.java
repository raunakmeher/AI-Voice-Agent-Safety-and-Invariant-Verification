package com.vigilant.safety.persistence;

import java.util.Objects;

public record DecisionWrite(Kind kind, StoredSafetyDecision decision) {

	public enum Kind {
		RECORDED,
		DUPLICATE,
		RETRY
	}

	public DecisionWrite {
		Objects.requireNonNull(kind, "kind");
		if (kind == Kind.RETRY) {
			decision = null;
		}
		else {
			Objects.requireNonNull(decision, "decision");
		}
	}

	public static DecisionWrite recorded(StoredSafetyDecision decision) {
		return new DecisionWrite(Kind.RECORDED, decision);
	}

	public static DecisionWrite duplicate(StoredSafetyDecision decision) {
		return new DecisionWrite(Kind.DUPLICATE, decision);
	}

	public static DecisionWrite retry() {
		return new DecisionWrite(Kind.RETRY, null);
	}

}
