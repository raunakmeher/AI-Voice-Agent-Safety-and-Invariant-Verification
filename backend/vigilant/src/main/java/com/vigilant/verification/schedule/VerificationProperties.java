package com.vigilant.verification.schedule;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vigilant.verification")
public class VerificationProperties {

	private boolean workerEnabled = true;
	private long pollIntervalMs = 1000;
	private int batchSize = 20;
	private long claimLeaseMs = 30000;
	private String policyVersion = "illustrative-2026-01";

	public boolean workerEnabled() {
		return workerEnabled;
	}

	public void setWorkerEnabled(boolean workerEnabled) {
		this.workerEnabled = workerEnabled;
	}

	public long pollIntervalMs() {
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

	public String policyVersion() {
		return policyVersion;
	}

	public void setPolicyVersion(String policyVersion) {
		this.policyVersion = policyVersion;
	}

}
