package com.vigilant.verification.persistence;

import java.util.UUID;

public record VerificationJob(UUID jobId, UUID callId, long sequenceWatermark, int attemptCount) {
}
