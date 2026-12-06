package com.vigilant.transcription;

public class RecordingException extends RuntimeException {

	private final RecordingErrorCode code;

	public RecordingException(RecordingErrorCode code) {
		super(code.name());
		this.code = code;
	}

	public RecordingErrorCode code() { return code; }
}
