package com.vigilant.verification.orchestration;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.vigilant.execution.persistence.ToolExecutionRepository;
import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.safety.persistence.SafetyDecisionRepository;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.schedule.VerificationProperties;

@Component
public class VerificationContextLoader {

	private final CallEventRepository callEventRepository;
	private final SafetyDecisionRepository safetyDecisionRepository;
	private final ToolExecutionRepository toolExecutionRepository;
	private final VerificationProperties properties;

	public VerificationContextLoader(
			CallEventRepository callEventRepository,
			SafetyDecisionRepository safetyDecisionRepository,
			ToolExecutionRepository toolExecutionRepository,
			VerificationProperties properties) {
		this.callEventRepository = callEventRepository;
		this.safetyDecisionRepository = safetyDecisionRepository;
		this.toolExecutionRepository = toolExecutionRepository;
		this.properties = properties;
	}

	public VerificationContext load(UUID callId) {
		List<AdmittedCallEvent> timeline = callEventRepository.findAdmittedByCallIdOrderBySequenceNumber(callId);
		long watermark = timeline.stream().mapToLong(event -> event.event().sequenceNumber()).max().orElse(0L);
		return new VerificationContext(
				callId,
				timeline,
				safetyDecisionRepository.findByCallId(callId),
				toolExecutionRepository.findByCallId(callId),
				complete(timeline),
				watermark,
				properties.policyVersion());
	}

	private static boolean complete(List<AdmittedCallEvent> timeline) {
		if (timeline.isEmpty()) {
			return false;
		}
		boolean ended = timeline.stream().anyMatch(event -> event.event().eventType() == EventType.CALL_ENDED);
		if (!ended) {
			return false;
		}
		long expected = timeline.getFirst().event().sequenceNumber();
		for (AdmittedCallEvent event : timeline) {
			if (event.event().sequenceNumber() != expected) {
				return false;
			}
			expected++;
		}
		return true;
	}

}
