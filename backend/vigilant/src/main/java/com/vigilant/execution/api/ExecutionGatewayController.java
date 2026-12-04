package com.vigilant.execution.api;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.vigilant.execution.ExecutionGateway;
import com.vigilant.execution.ExecutionOutcome;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/safety")
public class ExecutionGatewayController {

	private final ExecutionGateway executionGateway;

	public ExecutionGatewayController(ExecutionGateway executionGateway) {
		this.executionGateway = executionGateway;
	}

	@PostMapping(path = "/execute", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<ExecuteToolResponse> execute(@Valid @RequestBody ExecuteToolRequest request) {
		ExecutionOutcome outcome = executionGateway.execute(request);
		return ResponseEntity.status(outcome.httpStatus()).body(outcome.response());
	}

}
