package com.vigilant.transcription.client;

import org.springframework.http.MediaType;

public interface TranscriptionClient {

	TranscriptionResult transcribe(byte[] audio, MediaType contentType);
}
