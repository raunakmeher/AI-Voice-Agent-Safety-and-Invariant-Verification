package com.vigilant.transcription;

import java.nio.file.Path;
import java.util.UUID;

public record StoredAudio(UUID mediaId, Path path, long byteSize, String sha256, String mediaType) {
}
