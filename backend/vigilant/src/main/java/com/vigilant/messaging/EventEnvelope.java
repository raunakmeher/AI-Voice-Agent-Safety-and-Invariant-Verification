package com.vigilant.messaging;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.persistence.NewCallEvent;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kafka payload for one call event. Admission is a server-written field.
 * A payload property named admission is not provenance.
 */
public record EventEnvelope(
		int envelopeVersion,
		UUID eventId,
		UUID callId,
		long sequenceNumber,
		EventType eventType,
		Instant occurredAt,
		Instant receivedAt,
		String schemaVersion,
		EventAdmission admission,
		Map<String, Object> payload
) {

	public static final int VERSION = 1;

	public static EventEnvelope create(
			NewCallEvent event,
			Instant receivedAt,
			EventAdmission admission,
			JsonMapper jsonMapper) {
		Map<String, Object> payload = jsonMapper.readValue(event.payloadJson(), new tools.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {
		});
		Object schema = payload.get("schemaVersion");
		String schemaVersion = schema instanceof String text && !text.isBlank() ? text : null;
		return new EventEnvelope(
				VERSION,
				event.eventId(),
				event.callId(),
				event.sequenceNumber(),
				event.eventType(),
				event.occurredAt(),
				receivedAt,
				schemaVersion,
				admission,
				payload);
	}

	public String toJson(JsonMapper jsonMapper) {
		LinkedHashMap<String, Object> body = new LinkedHashMap<>();
		body.put("envelopeVersion", envelopeVersion);
		body.put("eventId", eventId.toString());
		body.put("callId", callId.toString());
		body.put("sequenceNumber", sequenceNumber);
		body.put("eventType", eventType.name());
		body.put("occurredAt", occurredAt.toString());
		body.put("receivedAt", receivedAt.toString());
		if (schemaVersion != null) {
			body.put("schemaVersion", schemaVersion);
		}
		body.put("admission", admission.name());
		body.put("payload", payload);
		return jsonMapper.writeValueAsString(body);
	}

	public static EventEnvelope parse(String raw, JsonMapper jsonMapper) {
		JsonNode node;
		try {
			node = jsonMapper.readTree(raw);
		}
		catch (RuntimeException exception) {
			throw new PermanentEventException("INVALID_ENVELOPE");
		}
		if (node == null || !node.isObject()) {
			throw new PermanentEventException("INVALID_ENVELOPE");
		}
		if (node.path("envelopeVersion").asInt(-1) != VERSION) {
			throw new PermanentEventException("INVALID_ENVELOPE");
		}
		try {
			UUID eventId = UUID.fromString(text(node, "eventId"));
			UUID callId = UUID.fromString(text(node, "callId"));
			long sequenceNumber = node.path("sequenceNumber").asLong(-1);
			if (sequenceNumber < 0 || !node.path("sequenceNumber").isNumber()) {
				throw new PermanentEventException("INVALID_ENVELOPE");
			}
			EventType eventType = EventType.valueOf(text(node, "eventType"));
			Instant occurredAt = Instant.parse(text(node, "occurredAt"));
			Instant receivedAt = Instant.parse(text(node, "receivedAt"));
			EventAdmission admission = EventAdmission.valueOf(text(node, "admission"));
			JsonNode payloadNode = node.get("payload");
			if (payloadNode == null || !payloadNode.isObject()) {
				throw new PermanentEventException("INVALID_ENVELOPE");
			}
			Map<String, Object> payload = jsonMapper.convertValue(payloadNode, new tools.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {
			});
			String schemaVersion = node.hasNonNull("schemaVersion") ? node.path("schemaVersion").asString() : null;
			return new EventEnvelope(
					VERSION,
					eventId,
					callId,
					sequenceNumber,
					eventType,
					occurredAt,
					receivedAt,
					schemaVersion,
					admission,
					payload);
		}
		catch (PermanentEventException exception) {
			throw exception;
		}
		catch (RuntimeException exception) {
			throw new PermanentEventException("INVALID_ENVELOPE");
		}
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		if (value == null || !value.isString() || value.asString().isBlank()) {
			throw new PermanentEventException("INVALID_ENVELOPE");
		}
		return value.asString();
	}

}
