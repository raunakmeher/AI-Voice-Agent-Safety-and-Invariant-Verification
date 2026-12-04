package com.vigilant.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vigilant.messaging")
public class MessagingProperties {

	private String eventsTopic = "vigilant.events";
	private String dlqTopic = "vigilant.events.dlq";
	private String consumerGroup = "vigilant.event-processor";
	private int concurrency = 1;
	private int partitions = 4;
	private int maxAttempts = 3;
	private long retryDelayMs = 1000;
	private int maxDeferrals = 10;

	public String eventsTopic() {
		return eventsTopic;
	}

	public void setEventsTopic(String eventsTopic) {
		this.eventsTopic = eventsTopic;
	}

	public String dlqTopic() {
		return dlqTopic;
	}

	public void setDlqTopic(String dlqTopic) {
		this.dlqTopic = dlqTopic;
	}

	public String consumerGroup() {
		return consumerGroup;
	}

	public void setConsumerGroup(String consumerGroup) {
		this.consumerGroup = consumerGroup;
	}

	public int concurrency() {
		return concurrency;
	}

	public void setConcurrency(int concurrency) {
		this.concurrency = concurrency;
	}

	public int partitions() {
		return partitions;
	}

	public void setPartitions(int partitions) {
		this.partitions = partitions;
	}

	public int maxAttempts() {
		return maxAttempts;
	}

	public void setMaxAttempts(int maxAttempts) {
		this.maxAttempts = maxAttempts;
	}

	public long retryDelayMs() {
		return retryDelayMs;
	}

	public void setRetryDelayMs(long retryDelayMs) {
		this.retryDelayMs = retryDelayMs;
	}

	public int maxDeferrals() {
		return maxDeferrals;
	}

	public void setMaxDeferrals(int maxDeferrals) {
		this.maxDeferrals = maxDeferrals;
	}

}
