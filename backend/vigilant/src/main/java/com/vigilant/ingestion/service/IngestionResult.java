package com.vigilant.ingestion.service;

import java.util.UUID;

import org.springframework.http.HttpStatus;

import com.vigilant.ingestion.api.EventIngestionResponse;
import com.vigilant.ingestion.domain.IngestionStatus;

public record IngestionResult(HttpStatus status, EventIngestionResponse response) {

	public static IngestionResult accepted(UUID eventId) {
		return new IngestionResult(
				HttpStatus.ACCEPTED,
				new EventIngestionResponse(eventId, IngestionStatus.ACCEPTED, "Event accepted"));
	}

	public static IngestionResult duplicate(UUID eventId) {
		return new IngestionResult(
				HttpStatus.OK,
				new EventIngestionResponse(eventId, IngestionStatus.DUPLICATE, "Identical event already ingested"));
	}

}
