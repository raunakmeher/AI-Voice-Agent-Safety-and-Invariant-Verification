package com.vigilant.transcription;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record SpeakerAssignmentRequest(@NotNull UUID segmentId, @NotNull TranscriptSpeaker speaker) {
}
