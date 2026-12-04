package com.vigilant.ingestion.transcript;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.transcript.TranscriptPayloadException.FieldError;

@Component
public class TranscriptProfileValidator {

	public static final String SCHEMA_VERSION = "vigilant.transcript.v1";

	private static final List<String> SIMULATED = List.of("SIMULATED");
	private static final List<String> SIMULATED_OR_SPEECH = List.of("SIMULATED", "SPEECH_TO_TEXT");
	private static final List<String> SIMULATED_OR_RUNTIME = List.of("SIMULATED", "EXECUTION_RUNTIME");
	private static final Set<String> SENSITIVE_KEY_PARTS = Set.of(
			"password", "secret", "token", "ssn", "taxid", "accountnumber", "cardnumber",
			"cvv", "cvc", "balance", "amount", "routingnumber", "dateofbirth", "credential", "authorization");
	private static final Pattern TOKEN = Pattern.compile("^[A-Za-z][A-Za-z0-9._-]{0,99}$");
	private static final Pattern VERSION_TOKEN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,49}$");
	private static final Pattern SCOPE_TOKEN = Pattern.compile("^[a-z][a-z0-9-]{0,63}$");
	private static final Pattern LANGUAGE = Pattern.compile("^[a-zA-Z]{2,3}(-[A-Za-z0-9]{2,8})*$");
	private static final Pattern OUTCOME_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,63}$");
	private static final Pattern RESULT_REF = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$");
	private static final Pattern MEDIA_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}$");
	private static final Pattern ARGUMENT_KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
	private static final Pattern LOCALE = Pattern.compile("^[a-z]{2}(-[A-Z]{2})?$");
	private static final Pattern SSN = Pattern.compile("\\d{3}-\\d{2}-\\d{4}");
	private static final int MAX_TEXT = 8000;
	private static final int MAX_ARGUMENTS = 20;

	public void validate(EventIngestionRequest request) {
		Map<String, Object> payload = request.payload();
		if (payload == null || !payload.containsKey("schemaVersion")) {
			return;
		}
		Check check = new Check(request, payload);
		if (!SCHEMA_VERSION.equals(payload.get("schemaVersion"))) {
			check.add("payload.schemaVersion", "must be " + SCHEMA_VERSION);
			throw check.failure();
		}
		switch (request.eventType()) {
			case CALL_STARTED -> validateCallStarted(check);
			case CALL_ENDED -> validateCallEnded(check);
			case IDENTITY_VERIFIED -> validateIdentity(check);
			case CUSTOMER_MESSAGE, AGENT_RESPONSE -> validateDialogue(check);
			case DISCLOSURE_PROVIDED -> validateDisclosure(check);
			case CONSENT_GRANTED, CONSENT_REVOKED -> validateConsent(check);
			case TOOL_REQUESTED -> validateToolRequested(check);
			case TOOL_EXECUTED -> validateToolExecuted(check);
		}
		if (!check.errors.isEmpty()) {
			throw check.failure();
		}
	}

	private void validateCallStarted(Check check) {
		check.rejectUnknown(Set.of("schemaVersion", "source", "channel", "locale", "correlationId"));
		requireSource(check, SIMULATED);
		requireEnum(check, "channel", List.of("VOICE_SIMULATION", "VOICE"));
		optionalToken(check, "locale", LOCALE, "must be a locale such as en-US");
		uuidField(check, "correlationId", false, false);
	}

	private void validateCallEnded(Check check) {
		check.rejectUnknown(Set.of("schemaVersion", "source", "reason", "correlationId"));
		requireSource(check, SIMULATED);
		requireEnum(check, "reason", List.of("COMPLETED", "CUSTOMER_HANGUP", "AGENT_ENDED", "ERROR"));
		uuidField(check, "correlationId", false, false);
	}

	private void validateIdentity(Check check) {
		check.rejectUnknown(Set.of(
				"schemaVersion", "source", "method", "outcome", "evidenceEventIds", "correlationId"));
		requireSource(check, SIMULATED);
		requireEnum(check, "method", List.of("KNOWLEDGE", "ONE_TIME_CODE", "DOCUMENT"));
		requireEnum(check, "outcome", List.of("PASSED", "FAILED"));
		requireUuidList(check, "evidenceEventIds");
		uuidField(check, "correlationId", false, false);
	}

	private void validateDialogue(Check check) {
		check.rejectUnknown(Set.of(
				"schemaVersion", "source", "speaker", "text", "correlationId",
				"causedByEventId", "revisesEventId", "speech"));
		String source = requireSource(check, SIMULATED_OR_SPEECH);
		String expectedSpeaker = check.request.eventType() == EventType.CUSTOMER_MESSAGE ? "CUSTOMER" : "AGENT";
		requireEnum(check, "speaker", List.of(expectedSpeaker));
		requireText(check, "text", MAX_TEXT);
		uuidField(check, "correlationId", true, false);
		uuidField(check, "causedByEventId", false, true);
		uuidField(check, "revisesEventId", false, true);
		validateSpeech(check, "SPEECH_TO_TEXT".equals(source));
	}

	private void validateDisclosure(Check check) {
		check.rejectUnknown(Set.of(
				"schemaVersion", "source", "correlationId", "disclosureId", "text",
				"policyVersion", "speech", "causedByEventId"));
		String source = requireSource(check, SIMULATED_OR_SPEECH);
		uuidField(check, "correlationId", true, false);
		requireToken(check, "disclosureId", TOKEN, "must be a token");
		requireText(check, "text", MAX_TEXT);
		requireToken(check, "policyVersion", VERSION_TOKEN, "must be a version token");
		uuidField(check, "causedByEventId", false, true);
		validateSpeech(check, "SPEECH_TO_TEXT".equals(source));
	}

	private void validateConsent(Check check) {
		check.rejectUnknown(Set.of(
				"schemaVersion", "source", "correlationId", "scope", "method",
				"policyVersion", "evidenceEventIds", "causedByEventId"));
		requireSource(check, SIMULATED);
		uuidField(check, "correlationId", true, false);
		requireScope(check);
		requireEnum(check, "method", List.of("VERBAL", "WRITTEN"));
		requireToken(check, "policyVersion", VERSION_TOKEN, "must be a version token");
		requireUuidList(check, "evidenceEventIds");
		uuidField(check, "causedByEventId", false, true);
	}

	private void validateToolRequested(Check check) {
		check.rejectUnknown(Set.of(
				"schemaVersion", "source", "correlationId", "actionId", "toolName",
				"arguments", "causedByEventId"));
		requireSource(check, SIMULATED_OR_RUNTIME);
		uuidField(check, "correlationId", true, false);
		uuidField(check, "actionId", true, false);
		requireToken(check, "toolName", TOKEN, "must be a token");
		validateArguments(check);
		uuidField(check, "causedByEventId", false, true);
	}

	private void validateToolExecuted(Check check) {
		check.rejectUnknown(Set.of(
				"schemaVersion", "source", "correlationId", "actionId", "toolName", "status",
				"evidenceTrust", "resultRef", "outcomeCode", "causedByEventId"),
				Map.of(
						"result", "must not include tool output",
						"output", "must not include tool output",
						"response", "must not include tool output",
						"data", "must not include tool output",
						"body", "must not include tool output"));
		String source = requireSource(check, SIMULATED_OR_RUNTIME);
		uuidField(check, "correlationId", true, false);
		uuidField(check, "actionId", true, false);
		requireToken(check, "toolName", TOKEN, "must be a token");
		requireEnum(check, "status", List.of("SUCCEEDED", "FAILED"));
		String trust = requireEnum(check, "evidenceTrust", List.of("SIMULATED", "TRUSTED"));
		if ("SIMULATED".equals(source) && trust != null && !"SIMULATED".equals(trust)) {
			check.add("payload.evidenceTrust", "must be SIMULATED when source is SIMULATED");
		}
		if ("EXECUTION_RUNTIME".equals(source) && trust != null && !"TRUSTED".equals(trust)) {
			check.add("payload.evidenceTrust", "must be TRUSTED when source is EXECUTION_RUNTIME");
		}
		boolean trusted = "TRUSTED".equals(trust);
		if (check.payload.containsKey("resultRef") && !trusted) {
			check.add("payload.resultRef", "is only allowed for trusted execution evidence");
		}
		if (check.payload.containsKey("outcomeCode") && !trusted) {
			check.add("payload.outcomeCode", "is only allowed for trusted execution evidence");
		}
		if (trusted) {
			optionalToken(check, "resultRef", RESULT_REF, "must be an opaque reference");
			optionalToken(check, "outcomeCode", OUTCOME_CODE, "must be an outcome code");
		}
		uuidField(check, "causedByEventId", false, true);
	}

	private String requireSource(Check check, List<String> allowed) {
		return requireEnum(check, "source", allowed);
	}

	private void validateSpeech(Check check, boolean required) {
		if (!required) {
			if (check.payload.containsKey("speech")) {
				check.add("payload.speech", "is only allowed when source is SPEECH_TO_TEXT");
			}
			return;
		}
		if (!check.payload.containsKey("speech")) {
			check.add("payload.speech", "is required");
			return;
		}
		Object value = check.payload.get("speech");
		if (!(value instanceof Map<?, ?> raw)) {
			check.add("payload.speech", "must be an object");
			return;
		}
		Map<String, Object> speech = castMap(raw);
		if (speech == null) {
			check.add("payload.speech", "must be an object");
			return;
		}
		Set<String> allowed = Set.of(
				"provider", "model", "language", "confidence", "mediaId", "offsetStartMs", "offsetEndMs");
		for (String key : speech.keySet()) {
			if (!allowed.contains(key)) {
				check.add("payload.speech." + key, "is not allowed");
			}
		}
		requireBoundedString(speech, check, "payload.speech.provider", "provider", 100);
		requireBoundedString(speech, check, "payload.speech.model", "model", 100);
		requirePattern(speech, check, "payload.speech.language", "language", LANGUAGE, "must be a language tag");
		requireConfidence(speech, check);
		requirePattern(speech, check, "payload.speech.mediaId", "mediaId", MEDIA_ID, "must be a media reference");
		Long start = requireWholeNumber(speech, check, "payload.speech.offsetStartMs", "offsetStartMs");
		Long end = requireWholeNumber(speech, check, "payload.speech.offsetEndMs", "offsetEndMs");
		if (start != null && start < 0) {
			check.add("payload.speech.offsetStartMs", "must be zero or greater");
		}
		if (end != null && end < 0) {
			check.add("payload.speech.offsetEndMs", "must be zero or greater");
		}
		else if (end != null && start != null && start >= 0 && end < start) {
			check.add("payload.speech.offsetEndMs", "must be greater than or equal to offsetStartMs");
		}
	}

	private void validateArguments(Check check) {
		if (!check.payload.containsKey("arguments")) {
			check.add("payload.arguments", "is required");
			return;
		}
		Object value = check.payload.get("arguments");
		if (!(value instanceof Map<?, ?> raw)) {
			check.add("payload.arguments", "must be an object");
			return;
		}
		Map<String, Object> arguments = castMap(raw);
		if (arguments == null) {
			check.add("payload.arguments", "must be an object");
			return;
		}
		if (arguments.size() > MAX_ARGUMENTS) {
			check.add("payload.arguments", "must contain at most " + MAX_ARGUMENTS + " entries");
		}
		for (Map.Entry<String, Object> entry : arguments.entrySet()) {
			String path = "payload.arguments." + entry.getKey();
			if (!ARGUMENT_KEY.matcher(entry.getKey()).matches()) {
				check.add(path, "has an invalid name");
			}
			else if (sensitiveKey(entry.getKey())) {
				check.add(path, "must not carry sensitive data");
			}
			validateArgumentValue(check, path, entry.getValue());
		}
	}

	private void validateArgumentValue(Check check, String path, Object value) {
		if (value == null || value instanceof Boolean) {
			return;
		}
		if (value instanceof String text) {
			if (text.length() > 64) {
				check.add(path, "must be at most 64 characters");
				return;
			}
			if (sensitiveNumber(text)) {
				check.add(path, "must not carry sensitive data");
			}
			return;
		}
		if (value instanceof Number number) {
			if (tooManyDigits(number)) {
				check.add(path, "must not carry sensitive data");
			}
			return;
		}
		check.add(path, "must be a short string, number, or boolean");
	}

	private void requireScope(Check check) {
		Object value = check.payload.get("scope");
		if (!(value instanceof List<?> scopes) || scopes.isEmpty() || scopes.size() > 20) {
			check.add("payload.scope", "must contain between 1 and 20 scope tokens");
			return;
		}
		Set<String> seen = new HashSet<>();
		for (int index = 0; index < scopes.size(); index++) {
			Object item = scopes.get(index);
			String path = "payload.scope[" + index + "]";
			if (!(item instanceof String token) || !SCOPE_TOKEN.matcher(token).matches()) {
				check.add(path, "must be a scope token");
				continue;
			}
			if (!seen.add(token)) {
				check.add(path, "must not contain duplicates");
			}
		}
	}

	private void requireUuidList(Check check, String field) {
		Object value = check.payload.get(field);
		if (!(value instanceof List<?> values) || values.isEmpty() || values.size() > 20) {
			check.add("payload." + field, "must contain between 1 and 20 UUIDs");
			return;
		}
		Set<UUID> seen = new HashSet<>();
		for (int index = 0; index < values.size(); index++) {
			String path = "payload." + field + "[" + index + "]";
			UUID id = parseUuid(check, path, values.get(index));
			if (id == null) {
				continue;
			}
			if (!seen.add(id)) {
				check.add(path, "must not contain duplicates");
			}
			if (id.equals(check.request.eventId())) {
				check.add(path, "must not reference this event");
			}
		}
	}

	private String requireEnum(Check check, String field, List<String> allowed) {
		Object value = check.payload.get(field);
		if (value instanceof String text && allowed.contains(text)) {
			return text;
		}
		check.add("payload." + field, "must be one of " + String.join(", ", allowed));
		return null;
	}

	private void requireText(Check check, String field, int max) {
		requireBoundedString(check.payload, check, "payload." + field, field, max, false);
	}

	private void requireToken(Check check, String field, Pattern pattern, String message) {
		Object value = check.payload.get(field);
		if (!(value instanceof String text) || !pattern.matcher(text).matches()) {
			check.add("payload." + field, message);
		}
	}

	private void optionalToken(Check check, String field, Pattern pattern, String message) {
		if (!check.payload.containsKey(field)) {
			return;
		}
		requireToken(check, field, pattern, message);
	}

	private void uuidField(Check check, String field, boolean required, boolean eventReference) {
		if (!check.payload.containsKey(field)) {
			if (required) {
				check.add("payload." + field, "is required");
			}
			return;
		}
		UUID id = parseUuid(check, "payload." + field, check.payload.get(field));
		if (eventReference && id != null && id.equals(check.request.eventId())) {
			check.add("payload." + field, "must not reference this event");
		}
	}

	private UUID parseUuid(Check check, String path, Object value) {
		if (value instanceof String text) {
			try {
				return UUID.fromString(text);
			}
			catch (IllegalArgumentException exception) {
				check.add(path, "must be a UUID");
				return null;
			}
		}
		check.add(path, "must be a UUID");
		return null;
	}

	private void requireBoundedString(
			Map<String, Object> source,
			Check check,
			String path,
			String field,
			int max) {
		requireBoundedString(source, check, path, field, max, false);
	}

	private void requireBoundedString(
			Map<String, Object> source,
			Check check,
			String path,
			String field,
			int max,
			boolean allowBlank) {
		if (!source.containsKey(field)) {
			check.add(path, "is required");
			return;
		}
		Object value = source.get(field);
		if (!(value instanceof String text)) {
			check.add(path, "must be a string");
			return;
		}
		if (!allowBlank && text.isBlank()) {
			check.add(path, "must not be blank");
			return;
		}
		if (text.length() > max) {
			check.add(path, "must be at most " + max + " characters");
		}
	}

	private void requirePattern(
			Map<String, Object> source,
			Check check,
			String path,
			String field,
			Pattern pattern,
			String message) {
		if (!source.containsKey(field)) {
			check.add(path, "is required");
			return;
		}
		Object value = source.get(field);
		if (!(value instanceof String text) || !pattern.matcher(text).matches() || text.contains("..")) {
			check.add(path, message);
		}
	}

	private void requireConfidence(Map<String, Object> speech, Check check) {
		if (!speech.containsKey("confidence")) {
			check.add("payload.speech.confidence", "is required");
			return;
		}
		BigDecimal confidence = toDecimal(speech.get("confidence"));
		if (confidence == null
				|| confidence.compareTo(BigDecimal.ZERO) < 0
				|| confidence.compareTo(BigDecimal.ONE) > 0) {
			check.add("payload.speech.confidence", "must be between 0 and 1");
		}
	}

	private Long requireWholeNumber(Map<String, Object> source, Check check, String path, String field) {
		if (!source.containsKey(field)) {
			check.add(path, "is required");
			return null;
		}
		Long whole = wholeNumber(source.get(field));
		if (whole == null) {
			check.add(path, "must be a whole number");
			return null;
		}
		return whole;
	}

	private static boolean sensitiveKey(String key) {
		String normalized = key.replaceAll("[^A-Za-z]", "").toLowerCase(Locale.ROOT);
		if (normalized.equals("pan") || normalized.equals("pin") || normalized.equals("dob") || normalized.equals("otp")) {
			return true;
		}
		for (String part : SENSITIVE_KEY_PARTS) {
			if (normalized.contains(part)) {
				return true;
			}
		}
		return false;
	}

	private static boolean sensitiveNumber(String value) {
		if (SSN.matcher(value).matches()) {
			return true;
		}
		String digits = value.replaceAll("[\\s-]", "");
		return digits.matches("\\d{13,19}");
	}

	private static boolean tooManyDigits(Number number) {
		BigDecimal decimal = number instanceof Double || number instanceof Float
				? BigDecimal.valueOf(number.doubleValue())
				: new BigDecimal(number.toString());
		decimal = decimal.abs().stripTrailingZeros();
		int integerDigits = Math.max(decimal.precision() - decimal.scale(), 0);
		return integerDigits >= 12;
	}

	private static BigDecimal toDecimal(Object value) {
		if (value instanceof BigDecimal decimal) {
			return decimal;
		}
		if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
			return BigDecimal.valueOf(((Number) value).longValue());
		}
		if (value instanceof Double number && Double.isFinite(number)) {
			return BigDecimal.valueOf(number);
		}
		if (value instanceof Float number && Float.isFinite(number)) {
			return BigDecimal.valueOf(number.doubleValue());
		}
		return null;
	}

	private static Long wholeNumber(Object value) {
		if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
			return ((Number) value).longValue();
		}
		if (value instanceof BigDecimal decimal && decimal.stripTrailingZeros().scale() <= 0) {
			try {
				return decimal.longValueExact();
			}
			catch (ArithmeticException exception) {
				return null;
			}
		}
		if (value instanceof Double number && Double.isFinite(number) && number == Math.rint(number)) {
			return number.longValue();
		}
		return null;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> castMap(Map<?, ?> raw) {
		for (Map.Entry<?, ?> entry : raw.entrySet()) {
			if (!(entry.getKey() instanceof String)) {
				return null;
			}
		}
		return (Map<String, Object>) raw;
	}

	private static final class Check {

		private final EventIngestionRequest request;
		private final Map<String, Object> payload;
		private final List<FieldError> errors = new ArrayList<>();

		private Check(EventIngestionRequest request, Map<String, Object> payload) {
			this.request = request;
			this.payload = payload;
		}

		private void add(String field, String message) {
			errors.add(new FieldError(field, message));
		}

		private void rejectUnknown(Set<String> allowed) {
			rejectUnknown(allowed, Map.of());
		}

		private void rejectUnknown(Set<String> allowed, Map<String, String> messages) {
			for (String key : payload.keySet()) {
				if (!allowed.contains(key)) {
					add("payload." + key, messages.getOrDefault(key, "is not allowed"));
				}
			}
		}

		private TranscriptPayloadException failure() {
			return new TranscriptPayloadException(errors);
		}

	}

}
