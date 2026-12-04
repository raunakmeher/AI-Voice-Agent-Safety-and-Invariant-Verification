package com.vigilant.safety;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.vigilant.safety.api.SafetyAuthorizationRequest;
import com.vigilant.safety.persistence.DecisionWrite;
import com.vigilant.safety.persistence.SafetyDecisionRepository;

@Service
public class SafetyAuthorizationService {

	private static final Logger log = LoggerFactory.getLogger(SafetyAuthorizationService.class);

	private final SafetyGateService safetyGateService;
	private final SafetyDecisionRepository safetyDecisionRepository;
	private final TransactionTemplate transactionTemplate;

	public SafetyAuthorizationService(
			PlatformTransactionManager transactionManager,
			SafetyGateService safetyGateService,
			SafetyDecisionRepository safetyDecisionRepository) {
		this.safetyGateService = safetyGateService;
		this.safetyDecisionRepository = safetyDecisionRepository;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		this.transactionTemplate.setTimeout(10);
	}

	public SafetyAuthorizationResult authorize(SafetyAuthorizationRequest request) {
		DecisionWrite write = attempt(request);
		if (write.kind() == DecisionWrite.Kind.RETRY) {
			write = attempt(request);
		}
		return toResult(request, write);
	}

	private DecisionWrite attempt(SafetyAuthorizationRequest request) {
		try {
			return requireWrite(transactionTemplate.execute(status -> {
				SafetyDecision decision = safetyGateService.authorize(
						request.callId(), request.actionId(), request.toolName());
				return safetyDecisionRepository.save(request.decisionId(), decision);
			}));
		}
		catch (DataIntegrityViolationException exception) {
			log.warn("Integrity constraint rejected safety decision {}", request.decisionId());
			return requireWrite(transactionTemplate.execute(status -> safetyDecisionRepository.classify(
					request.decisionId(), request.callId(), request.actionId(), request.toolName())));
		}
	}

	private SafetyAuthorizationResult toResult(SafetyAuthorizationRequest request, DecisionWrite write) {
		return switch (write.kind()) {
			case RECORDED -> {
				log.info("Recorded safety decision {}", request.decisionId());
				yield SafetyAuthorizationResult.recorded(write.decision());
			}
			case DUPLICATE -> {
				log.info("Duplicate safety decision {}", request.decisionId());
				yield SafetyAuthorizationResult.duplicate(write.decision());
			}
			case RETRY -> throw new IllegalStateException(
					"Could not persist safety decision " + request.decisionId());
		};
	}

	private static DecisionWrite requireWrite(DecisionWrite write) {
		if (write == null) {
			throw new IllegalStateException("Safety authorization transaction returned no decision");
		}
		return write;
	}

}
