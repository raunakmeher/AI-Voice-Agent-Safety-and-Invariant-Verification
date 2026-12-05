package com.vigilant.verification.schedule;

import org.springframework.stereotype.Component;

import com.vigilant.verification.persistence.VerificationJobRepository;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

@Component
public class VerificationMetrics {

	private final Counter failures;
	private final Timer latency;

	public VerificationMetrics(MeterRegistry registry, VerificationJobRepository jobs) {
		this.failures = Counter.builder("vigilant.verification.worker.failures").register(registry);
		this.latency = Timer.builder("vigilant.verification.latency").register(registry);
		io.micrometer.core.instrument.Gauge.builder("vigilant.verification.jobs.open", jobs, VerificationJobRepository::countOpen)
				.register(registry);
	}

	public void failed() {
		failures.increment();
	}

	public Timer latency() {
		return latency;
	}

}
