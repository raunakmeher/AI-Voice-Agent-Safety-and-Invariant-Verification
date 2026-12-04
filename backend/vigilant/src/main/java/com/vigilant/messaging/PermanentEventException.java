package com.vigilant.messaging;

/**
 * A message that will not become valid by retrying. The category is safe to store and publish.
 */
public class PermanentEventException extends RuntimeException {

	private final String category;

	public PermanentEventException(String category) {
		super(category);
		this.category = category;
	}

	public String category() {
		return category;
	}

}
