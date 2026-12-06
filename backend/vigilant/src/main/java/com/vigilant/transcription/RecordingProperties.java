package com.vigilant.transcription;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.util.unit.DataSize;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vigilant.transcription")
public class RecordingProperties {

	private Path storageDirectory = Path.of(System.getProperty("java.io.tmpdir"), "vigilant-private-audio");
	private DataSize maxUploadSize = DataSize.ofMegabytes(50);
	private boolean workerEnabled = true;
	private long pollIntervalMs = 1000;
	private Duration claimLease = Duration.ofMinutes(15);
	private int maxAttempts = 3;
	private long retryDelayMs = 5000;

	public Path getStorageDirectory() { return storageDirectory; }
	public void setStorageDirectory(Path storageDirectory) { this.storageDirectory = storageDirectory; }
	public DataSize getMaxUploadSize() { return maxUploadSize; }
	public void setMaxUploadSize(DataSize maxUploadSize) { this.maxUploadSize = maxUploadSize; }
	public boolean isWorkerEnabled() { return workerEnabled; }
	public void setWorkerEnabled(boolean workerEnabled) { this.workerEnabled = workerEnabled; }
	public long getPollIntervalMs() { return pollIntervalMs; }
	public void setPollIntervalMs(long pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }
	public Duration getClaimLease() { return claimLease; }
	public void setClaimLease(Duration claimLease) { this.claimLease = claimLease; }
	public int getMaxAttempts() { return maxAttempts; }
	public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
	public long getRetryDelayMs() { return retryDelayMs; }
	public void setRetryDelayMs(long retryDelayMs) { this.retryDelayMs = retryDelayMs; }

	public void validate() {
		if (storageDirectory == null || maxUploadSize == null || maxUploadSize.toBytes() < 1 ||
				maxUploadSize.toBytes() > 50L * 1024 * 1024 ||
				pollIntervalMs < 100 || claimLease == null || claimLease.isNegative() || claimLease.isZero() ||
				maxAttempts < 1 || maxAttempts > 10 || retryDelayMs < 0 || retryDelayMs > 300_000) {
			throw new IllegalArgumentException("Invalid transcription workflow configuration");
		}
	}
}
