package com.vigilant.ingestion.persistence;

public enum IngestionDecision {
	ACCEPTED,
	DUPLICATE,
	CONFLICT_EVENT,
	CONFLICT_SEQUENCE,
	RETRY
}
