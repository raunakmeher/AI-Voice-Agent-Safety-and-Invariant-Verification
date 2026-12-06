package com.vigilant.transcription;

import java.util.UUID;

public record RecordingUploadResponse(UUID jobId, UUID callId, UUID mediaId, TranscriptionStatus status) {
}
