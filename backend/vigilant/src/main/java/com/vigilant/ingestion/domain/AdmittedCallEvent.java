package com.vigilant.ingestion.domain;

import java.util.Objects;

/**
 * A call event plus the server-owned admission column.
 * Admission is not part of {@link CallEvent} and is not read from the payload.
 */
public record AdmittedCallEvent(CallEvent event, EventAdmission admission) {

	public AdmittedCallEvent {
		Objects.requireNonNull(event, "event");
		Objects.requireNonNull(admission, "admission");
	}

}
