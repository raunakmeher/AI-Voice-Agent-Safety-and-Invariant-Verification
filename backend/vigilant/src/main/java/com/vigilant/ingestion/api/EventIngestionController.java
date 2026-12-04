package com.vigilant.ingestion.api;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.vigilant.ingestion.service.EventIngestionService;
import com.vigilant.ingestion.service.IngestionResult;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/events")
public class EventIngestionController {

	private final EventIngestionService eventIngestionService;

	public EventIngestionController(EventIngestionService eventIngestionService) {
		this.eventIngestionService = eventIngestionService;
	}

	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<EventIngestionResponse> ingest(@Valid @RequestBody EventIngestionRequest request) {
		IngestionResult result = eventIngestionService.ingest(request);
		return ResponseEntity.status(result.status()).body(result.response());
	}

}
