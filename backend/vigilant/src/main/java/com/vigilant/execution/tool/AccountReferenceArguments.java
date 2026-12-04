package com.vigilant.execution.tool;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.vigilant.ingestion.transcript.TranscriptPayloadException;
import com.vigilant.ingestion.transcript.TranscriptPayloadException.FieldError;

public final class AccountReferenceArguments {

	static final String ACCOUNT_REF = "accountRef";
	static final String PRIMARY = "primary";
	static final String FAULT = "fault";

	private static final Pattern ACCOUNT_REF_TOKEN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
	private static final Set<String> SENSITIVE_PARTS = Set.of(
			"password", "secret", "token", "ssn", "taxid", "accountnumber", "cardnumber",
			"cvv", "cvc", "balance", "amount", "routingnumber", "dateofbirth", "credential", "authorization");

	private AccountReferenceArguments() {
	}

	public static String requireAccountRef(Map<String, Object> arguments) {
		List<FieldError> errors = new ArrayList<>();
		if (arguments.size() > 20) {
			errors.add(new FieldError("arguments", "must contain at most 20 entries"));
		}
		for (Map.Entry<String, Object> entry : arguments.entrySet()) {
			if (!entry.getKey().equals(ACCOUNT_REF)) {
				errors.add(new FieldError("arguments." + entry.getKey(), "is not supported"));
			}
			else if (sensitive(entry.getKey())) {
				errors.add(new FieldError("arguments." + entry.getKey(), "must not carry sensitive data"));
			}
		}
		Object value = arguments.get(ACCOUNT_REF);
		if (!(value instanceof String text) || !ACCOUNT_REF_TOKEN.matcher(text).matches()) {
			errors.add(new FieldError("arguments.accountRef", "must be an account reference token"));
		}
		if (!errors.isEmpty()) {
			throw new TranscriptPayloadException(errors);
		}
		return (String) value;
	}

	private static boolean sensitive(String key) {
		String normalized = key.replaceAll("[^A-Za-z]", "").toLowerCase(Locale.ROOT);
		for (String part : SENSITIVE_PARTS) {
			if (normalized.contains(part)) {
				return true;
			}
		}
		return false;
	}

}
