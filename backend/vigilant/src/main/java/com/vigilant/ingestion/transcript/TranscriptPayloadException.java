package com.vigilant.ingestion.transcript;

import java.util.List;

public class TranscriptPayloadException extends RuntimeException {

	private final List<FieldError> fieldErrors;

	public TranscriptPayloadException(List<FieldError> fieldErrors) {
		super("Transcript payload validation failed");
		this.fieldErrors = List.copyOf(fieldErrors);
	}

	public List<FieldError> fieldErrors() {
		return fieldErrors;
	}

	public record FieldError(String field, String message) {
	}

}
