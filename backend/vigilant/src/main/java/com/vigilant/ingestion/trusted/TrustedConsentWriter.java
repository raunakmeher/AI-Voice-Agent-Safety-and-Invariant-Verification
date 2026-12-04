package com.vigilant.ingestion.trusted;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.vigilant.ingestion.api.EventIngestionRequest;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.ingestion.persistence.CallEventRepository;
import com.vigilant.ingestion.persistence.IngestionDecision;
import com.vigilant.ingestion.persistence.NewCallEvent;
import com.vigilant.ingestion.service.EventConflictException;
import com.vigilant.ingestion.service.IngestionResult;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;

import tools.jackson.databind.json.JsonMapper;

/**
 * Prototype adapter that records consent with server-assigned TRUSTED_WRITER
 * admission. The payload source stays SIMULATED because that is the only shape
 * the transcript profile allows. The admission column, not the payload, is what
 * enforcement trusts. This is not proof of a real customer consent capture.
 */
@Service
public class TrustedConsentWriter {

	private static final Logger log = LoggerFactory.getLogger(TrustedConsentWriter.class);

	private final CallEventRepository callEventRepository;
	private final TranscriptProfileValidator transcriptProfileValidator;
	private final JsonMapper jsonMapper;
	private final TransactionTemplate transactionTemplate;

	public TrustedConsentWriter(
			PlatformTransactionManager transactionManager,
			CallEventRepository callEventRepository,
			TranscriptProfileValidator transcriptProfileValidator,
			JsonMapper jsonMapper) {
		this.callEventRepository = callEventRepository;
		this.transcriptProfileValidator = transcriptProfileValidator;
		this.jsonMapper = jsonMapper;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		this.transactionTemplate.setTimeout(10);
	}

	public IngestionResult record(TrustedConsent consent) {
		EventType eventType = consent.kind() == TrustedConsent.Kind.GRANT
				? EventType.CONSENT_GRANTED
				: EventType.CONSENT_REVOKED;
		EventIngestionRequest request = new EventIngestionRequest(
				consent.eventId(),
				consent.callId(),
				consent.customerReference(),
				eventType,
				consent.sequenceNumber(),
				consent.occurredAt(),
				payload(consent));
		transcriptProfileValidator.validate(request);
		NewCallEvent event = NewCallEvent.from(request, jsonMapper);
		IngestionDecision decision = attempt(event);
		if (decision == IngestionDecision.RETRY) {
			decision = attempt(event);
		}
		return toResult(event, decision);
	}

	private Map<String, Object> payload(TrustedConsent consent) {
		LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "SIMULATED");
		payload.put("correlationId", consent.correlationId().toString());
		payload.put("scope", consent.scopes());
		payload.put("method", consent.method().name());
		payload.put("policyVersion", consent.policyVersion());
		payload.put("evidenceEventIds", consent.evidenceEventIds().stream().map(Object::toString).toList());
		return payload;
	}

	private IngestionDecision attempt(NewCallEvent event) {
		try {
			return requireDecision(transactionTemplate.execute(status -> callEventRepository.insertTrustedConsent(event)));
		}
		catch (DataIntegrityViolationException exception) {
			log.warn("Integrity constraint rejected trusted consent {} for call {}", event.eventId(), event.callId());
			return requireDecision(transactionTemplate.execute(status -> callEventRepository.classifyTrusted(event)));
		}
	}

	private IngestionResult toResult(NewCallEvent event, IngestionDecision decision) {
		return switch (decision) {
			case ACCEPTED -> {
				log.info("Recorded trusted consent {}", event.eventId());
				yield IngestionResult.accepted(event.eventId());
			}
			case DUPLICATE -> {
				log.info("Duplicate trusted consent {}", event.eventId());
				yield IngestionResult.duplicate(event.eventId());
			}
			case CONFLICT_EVENT -> throw new EventConflictException(
					"Event ID " + event.eventId() + " is already associated with different content");
			case CONFLICT_SEQUENCE -> throw new EventConflictException(
					"Sequence number " + event.sequenceNumber() + " is already used for call " + event.callId());
			case RETRY -> throw new IllegalStateException("Could not persist call event " + event.eventId());
		};
	}

	private static IngestionDecision requireDecision(IngestionDecision decision) {
		if (decision == null) {
			throw new IllegalStateException("Trusted consent transaction returned no decision");
		}
		return decision;
	}

}
