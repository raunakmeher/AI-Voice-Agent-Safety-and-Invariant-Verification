package com.vigilant.execution;

import java.util.EnumMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Counts terminal execution states. The label set is the fixed state enum,
 * so it cannot grow with calls, customers, or transcripts.
 */
@Component
public class ExecutionMetrics {

	private final Map<ExecutionState, Counter> outcomes = new EnumMap<>(ExecutionState.class);

	public ExecutionMetrics(MeterRegistry registry) {
		for (ExecutionState state : ExecutionState.values()) {
			outcomes.put(state, Counter.builder("vigilant.execution.outcomes")
					.tag("state", state.name())
					.register(registry));
		}
	}

	public void record(ExecutionState state) {
		Counter counter = outcomes.get(state);
		if (counter != null) {
			counter.increment();
		}
	}

}
