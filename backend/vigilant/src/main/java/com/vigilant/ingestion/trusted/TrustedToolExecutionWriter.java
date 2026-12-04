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
 * In-process writer for trusted tool execution. It has no HTTP route.
 * The payload's source and evidence trust are assigned here, and the insert
 * hardcodes admission TRUSTED_WRITER.
 */
@Service
public class TrustedToolExecutionWriter {

	private static final Logger log = LoggerFactory.getLogger(TrustedToolExecutionWriter.class);

	private final CallEventRepository callEventRepository;
	private final TranscriptProfileValidator transcriptProfileValidator;
	private final JsonMapper jsonMapper;
	private final TransactionTemplate transactionTemplate;

	public TrustedToolExecutionWriter(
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

	public IngestionResult record(TrustedToolExecution execution) {
		EventIngestionRequest request = new EventIngestionRequest(
				execution.eventId(),
				execution.callId(),
				execution.customerReference(),
				EventType.TOOL_EXECUTED,
				execution.sequenceNumber(),
				execution.occurredAt(),
				payload(execution));
		transcriptProfileValidator.validate(request);
		NewCallEvent event = NewCallEvent.from(request, jsonMapper);
		IngestionDecision decision = attempt(event);
		if (decision == IngestionDecision.RETRY) {
			decision = attempt(event);
		}
		return toResult(event, decision);
	}

	private Map<String, Object> payload(TrustedToolExecution execution) {
		LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
		payload.put("schemaVersion", TranscriptProfileValidator.SCHEMA_VERSION);
		payload.put("source", "EXECUTION_RUNTIME");
		payload.put("correlationId", execution.correlationId().toString());
		payload.put("actionId", execution.actionId().toString());
		payload.put("toolName", execution.toolName());
		payload.put("status", execution.status().name());
		payload.put("evidenceTrust", "TRUSTED");
		if (execution.resultRef() != null) {
			payload.put("resultRef", execution.resultRef());
		}
		if (execution.outcomeCode() != null) {
			payload.put("outcomeCode", execution.outcomeCode());
		}
		if (execution.causedByEventId() != null) {
			payload.put("causedByEventId", execution.causedByEventId().toString());
		}
		return payload;
	}

	private IngestionDecision attempt(NewCallEvent event) {
		try {
			return requireDecision(transactionTemplate.execute(status -> callEventRepository.insertTrusted(event)));
		}
		catch (DataIntegrityViolationException exception) {
			log.warn("Integrity constraint rejected trusted event {} for call {}", event.eventId(), event.callId());
			return requireDecision(transactionTemplate.execute(status -> callEventRepository.classifyTrusted(event)));
		}
	}

	private IngestionResult toResult(NewCallEvent event, IngestionDecision decision) {
		return switch (decision) {
			case ACCEPTED -> {
				log.info("Recorded trusted tool execution {}", event.eventId());
				yield IngestionResult.accepted(event.eventId());
			}
			case DUPLICATE -> {
				log.info("Duplicate trusted tool execution {}", event.eventId());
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
			throw new IllegalStateException("Trusted event transaction returned no decision");
		}
		return decision;
	}

}
