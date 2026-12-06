package com.vigilant.transcription;

import java.io.IOException;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class RecordingUploadService {

	private final PrivateAudioStorage storage;
	private final TranscriptionService transcriptions;

	public RecordingUploadService(PrivateAudioStorage storage, TranscriptionService transcriptions) {
		this.storage = storage;
		this.transcriptions = transcriptions;
	}

	public TranscriptionJobCreateResult upload(MultipartFile file, String customerReference, UUID requestedCallId) {
		if (file == null || file.isEmpty() || customerReference == null || customerReference.isBlank() ||
				customerReference.length() > 100) {
			throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
		}
		UUID callId = requestedCallId == null ? UUID.randomUUID() : requestedCallId;
		StoredAudio stored;
		try {
			stored = storage.store(file.getInputStream());
		}
		catch (IOException exception) {
			throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
		}
		try {
			TranscriptionJobCreateResult result = transcriptions.createOrFind(new NewTranscriptionJob(
					UUID.randomUUID(), callId, customerReference, stored.mediaId(), stored.sha256(),
					stored.byteSize(), stored.mediaType(), null, null));
			if (!result.created()) storage.delete(stored.mediaId());
			return result;
		}
		catch (RuntimeException exception) {
			storage.delete(stored.mediaId());
			if (exception instanceof RecordingException recordingException) throw recordingException;
			throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
		}
	}
}
