package com.vigilant.error;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

public record ApiErrorResponse(
		Instant timestamp,
		int status,
		String error,
		String message,
		String path,
		@JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldViolation> fieldErrors
) {

	public record FieldViolation(String field, String message) {
	}

	public static ApiErrorResponse of(int status, String error, String message, String path) {
		return new ApiErrorResponse(Instant.now(), status, error, message, path, List.of());
	}

	public static ApiErrorResponse of(
			int status,
			String error,
			String message,
			String path,
			List<FieldViolation> fieldErrors) {
		return new ApiErrorResponse(Instant.now(), status, error, message, path, List.copyOf(fieldErrors));
	}

}
