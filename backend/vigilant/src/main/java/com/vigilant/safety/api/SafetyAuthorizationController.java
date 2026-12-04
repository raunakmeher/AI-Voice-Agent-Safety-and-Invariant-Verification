package com.vigilant.safety.api;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.vigilant.safety.SafetyAuthorizationResult;
import com.vigilant.safety.SafetyAuthorizationService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/safety")
public class SafetyAuthorizationController {

	private final SafetyAuthorizationService safetyAuthorizationService;

	public SafetyAuthorizationController(SafetyAuthorizationService safetyAuthorizationService) {
		this.safetyAuthorizationService = safetyAuthorizationService;
	}

	@PostMapping(path = "/authorize", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<SafetyAuthorizationResponse> authorize(
			@Valid @RequestBody SafetyAuthorizationRequest request) {
		SafetyAuthorizationResult result = safetyAuthorizationService.authorize(request);
		return ResponseEntity.status(result.httpStatus()).body(result.response());
	}

}
