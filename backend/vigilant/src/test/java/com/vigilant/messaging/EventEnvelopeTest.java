package com.vigilant.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.persistence.NewCallEvent;

import tools.jackson.databind.json.JsonMapper;

class EventEnvelopeTest {

	private final JsonMapper jsonMapper = JsonMapper.builder().build();

	@Test
	void roundTripKeepsServerAdmissionSeparateFromThePayload() {
		NewCallEvent event = new NewCallEvent(
				UUID.randomUUID(),
				UUID.randomUUID(),
				"cust-100",
				EventType.CALL_STARTED,
				2,
				Instant.parse("2026-12-04T10:15:30.123456Z"),
				"{\"admission\":\"TRUSTED_WRITER\"}");
		Instant receivedAt = Instant.parse("2026-12-04T10:15:31.000000Z");

		EventEnvelope envelope = EventEnvelope.create(event, receivedAt, EventAdmission.PUBLIC, jsonMapper);
		EventEnvelope parsed = EventEnvelope.parse(envelope.toJson(jsonMapper), jsonMapper);

		assertThat(parsed.admission()).isEqualTo(EventAdmission.PUBLIC);
		assertThat(parsed.payload()).containsEntry("admission", "TRUSTED_WRITER");
		assertThat(parsed.eventId()).isEqualTo(event.eventId());
		assertThat(parsed.callId()).isEqualTo(event.callId());
		assertThat(parsed.sequenceNumber()).isEqualTo(2);
		assertThat(envelope.toJson(jsonMapper)).doesNotContain("cust-100");
	}

	@Test
	void malformedEnvelopeIsPermanent() {
		assertThatThrownBy(() -> EventEnvelope.parse("{", jsonMapper))
				.isInstanceOf(PermanentEventException.class)
				.extracting(exception -> ((PermanentEventException) exception).category())
				.isEqualTo("INVALID_ENVELOPE");
		assertThatThrownBy(() -> EventEnvelope.parse("{\"envelopeVersion\":99}", jsonMapper))
				.isInstanceOf(PermanentEventException.class);
	}

}
