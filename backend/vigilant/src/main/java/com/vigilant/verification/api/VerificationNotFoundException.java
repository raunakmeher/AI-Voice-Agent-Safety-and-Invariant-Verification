package com.vigilant.verification.api;

public class VerificationNotFoundException extends RuntimeException {

	public VerificationNotFoundException() {
		super("Verification was not found");
	}

}
