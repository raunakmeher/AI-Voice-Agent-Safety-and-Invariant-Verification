package com.vigilant.transcription;

import java.util.List;
import java.util.UUID;

public record CommitResponse(UUID jobId, UUID callId, TranscriptionStatus status, List<UUID> eventIds) {
}
