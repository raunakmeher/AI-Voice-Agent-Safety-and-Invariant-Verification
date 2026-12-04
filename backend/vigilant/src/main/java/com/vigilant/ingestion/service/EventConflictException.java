package com.vigilant.ingestion.service;

public class EventConflictException extends RuntimeException {

	public EventConflictException(String message) {
		super(message);
	}

}
