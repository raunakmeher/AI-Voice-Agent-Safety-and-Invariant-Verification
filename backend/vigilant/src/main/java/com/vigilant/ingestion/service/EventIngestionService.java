package com.vigilant.ingestion.service;

import java.util.ArrayList;
import java.util.List;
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
import com.vigilant.ingestion.transcript.TranscriptPayloadException;
import com.vigilant.ingestion.transcript.TranscriptPayloadException.FieldError;
import com.vigilant.ingestion.transcript.TranscriptProfileValidator;

import tools.jackson.databind.json.JsonMapper;

@Service
public class EventIngestionService {

	private static final Logger log = LoggerFactory.getLogger(EventIngestionService.class);

	private final CallEventRepository callEventRepository;
	private final TranscriptProfileValidator transcriptProfileValidator;
	private final JsonMapper jsonMapper;
	private final TransactionTemplate transactionTemplate;

	public EventIngestionService(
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

	public IngestionResult ingest(EventIngestionRequest request) {
		transcriptProfileValidator.validate(request);
		rejectUntrustedPublicToolEvent(request);
		NewCallEvent event = NewCallEvent.from(request, jsonMapper);
		IngestionDecision decision = attempt(event);
		if (decision == IngestionDecision.RETRY) {
			decision = attempt(event);
		}
		return toResult(event, decision);
	}

	private IngestionDecision attempt(NewCallEvent event) {
		try {
			return requireDecision(transactionTemplate.execute(status -> callEventRepository.insert(event)));
		}
		catch (DataIntegrityViolationException exception) {
			log.warn("Integrity constraint rejected event {} for call {}", event.eventId(), event.callId());
			return requireDecision(transactionTemplate.execute(status -> callEventRepository.classify(event)));
		}
	}

	private IngestionResult toResult(NewCallEvent event, IngestionDecision decision) {
		return switch (decision) {
			case ACCEPTED -> {
				log.info("Accepted call event {}", event.eventId());
				yield IngestionResult.accepted(event.eventId());
			}
			case DUPLICATE -> {
				log.info("Duplicate call event {}", event.eventId());
				yield IngestionResult.duplicate(event.eventId());
			}
			case CONFLICT_EVENT -> throw new EventConflictException(
					"Event ID " + event.eventId() + " is already associated with different content");
			case CONFLICT_SEQUENCE -> throw new EventConflictException(
					"Sequence number " + event.sequenceNumber() + " is already used for call " + event.callId());
			case RETRY -> throw new IllegalStateException("Could not persist call event " + event.eventId());
		};
	}

	private static void rejectUntrustedPublicToolEvent(EventIngestionRequest request) {
		if (request.eventType() != EventType.TOOL_REQUESTED && request.eventType() != EventType.TOOL_EXECUTED) {
			return;
		}
		Map<String, Object> payload = request.payload();
		if (payload == null || !TranscriptProfileValidator.SCHEMA_VERSION.equals(payload.get("schemaVersion"))) {
			return;
		}
		List<FieldError> errors = new ArrayList<>();
		if (!"SIMULATED".equals(payload.get("source"))) {
			errors.add(new FieldError("payload.source", "must be SIMULATED"));
		}
		if (request.eventType() == EventType.TOOL_EXECUTED && !"SIMULATED".equals(payload.get("evidenceTrust"))) {
			errors.add(new FieldError("payload.evidenceTrust", "must be SIMULATED"));
		}
		if (!errors.isEmpty()) {
			throw new TranscriptPayloadException(errors);
		}
	}

	private static IngestionDecision requireDecision(IngestionDecision decision) {
		if (decision == null) {
			throw new IllegalStateException("Event ingestion transaction returned no decision");
		}
		return decision;
	}

}
