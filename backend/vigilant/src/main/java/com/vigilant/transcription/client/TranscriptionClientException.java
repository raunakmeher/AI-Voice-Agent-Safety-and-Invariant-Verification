package com.vigilant.transcription.client;

public class TranscriptionClientException extends RuntimeException {

	private final TranscriptionErrorCode errorCode;

	public TranscriptionClientException(TranscriptionErrorCode errorCode) {
		super(errorCode.name());
		this.errorCode = errorCode;
	}

	public TranscriptionErrorCode getErrorCode() {
		return errorCode;
	}
}
