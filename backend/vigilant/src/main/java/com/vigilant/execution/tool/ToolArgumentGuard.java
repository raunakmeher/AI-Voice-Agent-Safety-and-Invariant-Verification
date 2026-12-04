package com.vigilant.execution.tool;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.vigilant.ingestion.transcript.TranscriptPayloadException;
import com.vigilant.ingestion.transcript.TranscriptPayloadException.FieldError;

public final class ToolArgumentGuard {

	private static final Pattern KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
	private static final Pattern SENSITIVE_NUMBER = Pattern.compile("\\d{12,}");
	private static final Set<String> SENSITIVE_PARTS = Set.of(
			"password", "secret", "token", "ssn", "taxid", "accountnumber", "cardnumber",
			"cvv", "cvc", "balance", "amount", "routingnumber", "dateofbirth", "credential", "authorization");

	private ToolArgumentGuard() {
	}

	public static void check(Map<String, Object> arguments) {
		List<FieldError> errors = new ArrayList<>();
		if (arguments.size() > 20) {
			errors.add(new FieldError("arguments", "must contain at most 20 entries"));
		}
		for (Map.Entry<String, Object> entry : arguments.entrySet()) {
			String path = "arguments." + entry.getKey();
			if (!KEY.matcher(entry.getKey()).matches()) {
				errors.add(new FieldError(path, "has an invalid name"));
				continue;
			}
			if (sensitive(entry.getKey())) {
				errors.add(new FieldError(path, "must not carry sensitive data"));
				continue;
			}
			checkValue(errors, path, entry.getValue());
		}
		if (!errors.isEmpty()) {
			throw new TranscriptPayloadException(errors);
		}
	}

	private static void checkValue(List<FieldError> errors, String path, Object value) {
		if (value == null || value instanceof Boolean) {
			return;
		}
		if (value instanceof String text) {
			if (text.length() > 64 || SENSITIVE_NUMBER.matcher(text).find()) {
				errors.add(new FieldError(path, text.length() > 64
						? "must be at most 64 characters"
						: "must not carry sensitive data"));
			}
			return;
		}
		if (value instanceof Number number && SENSITIVE_NUMBER.matcher(number.toString()).find()) {
			errors.add(new FieldError(path, "must not carry sensitive data"));
			return;
		}
		if (!(value instanceof Number)) {
			errors.add(new FieldError(path, "must be a short string, number, or boolean"));
		}
	}

	private static boolean sensitive(String key) {
		String normalized = key.replaceAll("[^A-Za-z]", "").toLowerCase(Locale.ROOT);
		if (normalized.equals("pan") || normalized.equals("pin") || normalized.equals("dob") || normalized.equals("otp")) {
			return true;
		}
		for (String part : SENSITIVE_PARTS) {
			if (normalized.contains(part)) {
				return true;
			}
		}
		return false;
	}

}
