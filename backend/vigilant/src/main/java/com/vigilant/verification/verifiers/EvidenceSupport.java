package com.vigilant.verification.verifiers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.CallEvent;
import com.vigilant.ingestion.domain.EventAdmission;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;

final class EvidenceSupport {

	private EvidenceSupport() {
	}

	static boolean versioned(CallEvent event) {
		return TranscriptProfileValidator.SCHEMA_VERSION.equals(event.payload().get("schemaVersion"));
	}

	static String text(CallEvent event, String field) {
		Object value = event.payload().get(field);
		return value instanceof String string && !string.isBlank() ? string : null;
	}

	static UUID uuid(CallEvent event, String field) {
		return parseUuid(event.payload().get(field));
	}

	static List<UUID> uuidList(CallEvent event, String field) {
		Object value = event.payload().get(field);
		if (!(value instanceof List<?> items)) {
			return List.of();
		}
		List<UUID> ids = new ArrayList<>();
		for (Object item : items) {
			UUID id = parseUuid(item);
			if (id != null) {
				ids.add(id);
			}
		}
		return List.copyOf(ids);
	}

	static boolean trustedSucceeded(AdmittedCallEvent admitted) {
		CallEvent event = admitted.event();
		return admitted.admission() == EventAdmission.TRUSTED_WRITER
				&& event.eventType() == EventType.TOOL_EXECUTED
				&& versioned(event)
				&& "EXECUTION_RUNTIME".equals(text(event, "source"))
				&& "TRUSTED".equals(text(event, "evidenceTrust"))
				&& "SUCCEEDED".equals(text(event, "status"));
	}

	static boolean publicExecution(AdmittedCallEvent admitted) {
		return admitted.event().eventType() == EventType.TOOL_EXECUTED
				&& admitted.admission() != EventAdmission.TRUSTED_WRITER;
	}

	static boolean legacyExecution(AdmittedCallEvent admitted) {
		return admitted.event().eventType() == EventType.TOOL_EXECUTED && !versioned(admitted.event());
	}

	private static UUID parseUuid(Object value) {
		if (value instanceof UUID uuid) {
			return uuid;
		}
		if (value instanceof String text) {
			try {
				return UUID.fromString(text);
			}
			catch (IllegalArgumentException exception) {
				return null;
			}
		}
		return null;
	}

	static Map<String, Object> toolMeta(String toolName, UUID actionId) {
		java.util.LinkedHashMap<String, Object> metadata = new java.util.LinkedHashMap<>();
		if (toolName != null) {
			metadata.put("toolName", toolName);
		}
		if (actionId != null) {
			metadata.put("actionId", actionId.toString());
		}
		return Map.copyOf(metadata);
	}

}
