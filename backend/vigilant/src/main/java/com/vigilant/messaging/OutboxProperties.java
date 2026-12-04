package com.vigilant.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vigilant.outbox")
public class OutboxProperties {

	private boolean publisherEnabled = true;
	private long pollIntervalMs = 1000;
	private int batchSize = 50;
	private long claimLeaseMs = 30_000;
	private long sendTimeoutMs = 5000;

	public boolean isPublisherEnabled() {
		return publisherEnabled;
	}

	public void setPublisherEnabled(boolean publisherEnabled) {
		this.publisherEnabled = publisherEnabled;
	}

	public long getPollIntervalMs() {
		return pollIntervalMs;
	}

	public void setPollIntervalMs(long pollIntervalMs) {
		this.pollIntervalMs = pollIntervalMs;
	}

	public int batchSize() {
		return batchSize;
	}

	public void setBatchSize(int batchSize) {
		this.batchSize = batchSize;
	}

	public long claimLeaseMs() {
		return claimLeaseMs;
	}

	public void setClaimLeaseMs(long claimLeaseMs) {
		this.claimLeaseMs = claimLeaseMs;
	}

	public long sendTimeoutMs() {
		return sendTimeoutMs;
	}

	public void setSendTimeoutMs(long sendTimeoutMs) {
		this.sendTimeoutMs = sendTimeoutMs;
	}

}
