package com.vigilant.transcription;

import java.util.HashSet;
import java.util.Set;
import java.time.Instant;
import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "vigilant.transcription.worker-enabled", havingValue = "true", matchIfMissing = true)
public class TerminalAudioCleanupJob {

	private final PrivateAudioStorage storage;
	private final TranscriptionRepository repository;

	public TerminalAudioCleanupJob(PrivateAudioStorage storage, TranscriptionRepository repository) {
		this.storage = storage;
		this.repository = repository;
	}

	@Scheduled(fixedDelay = 60_000)
	public void removeTerminalFiles() {
		Set<java.util.UUID> terminal = new HashSet<>(repository.findTerminalMediaIds());
		Set<java.util.UUID> known = new HashSet<>(repository.findKnownMediaIds());
		for (java.util.UUID mediaId : storage.storedMediaIds()) {
			if (terminal.contains(mediaId)) storage.delete(mediaId);
		}
		storage.removeExpiredOrphans(known, Instant.now().minus(Duration.ofDays(1)));
	}
}
