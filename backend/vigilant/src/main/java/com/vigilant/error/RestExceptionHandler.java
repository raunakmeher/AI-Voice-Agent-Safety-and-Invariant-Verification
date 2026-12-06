package com.vigilant.error;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.vigilant.error.ApiErrorResponse.FieldViolation;
import com.vigilant.execution.ExecutionConflictException;
import com.vigilant.ingestion.service.EventConflictException;
import com.vigilant.ingestion.transcript.TranscriptPayloadException;
import com.vigilant.safety.SafetyDecisionConflictException;
import com.vigilant.transcription.client.TranscriptionClientException;
import com.vigilant.transcription.RecordingException;
import com.vigilant.verification.api.VerificationNotFoundException;
import com.vigilant.verification.api.VerificationRequestException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

@RestControllerAdvice
public class RestExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(RestExceptionHandler.class);

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiErrorResponse> handleValidation(
			MethodArgumentNotValidException exception,
			HttpServletRequest request) {
		List<FieldViolation> fieldErrors = exception.getBindingResult().getFieldErrors().stream()
				.map(error -> new FieldViolation(error.getField(), error.getDefaultMessage()))
				.toList();
		return ResponseEntity.badRequest().body(ApiErrorResponse.of(
				HttpStatus.BAD_REQUEST.value(),
				HttpStatus.BAD_REQUEST.getReasonPhrase(),
				"Validation failed",
				request.getRequestURI(),
				fieldErrors));
	}

	@ExceptionHandler(ConstraintViolationException.class)
	public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
			ConstraintViolationException exception,
			HttpServletRequest request) {
		List<FieldViolation> fieldErrors = exception.getConstraintViolations().stream()
				.map(violation -> new FieldViolation(violation.getPropertyPath().toString(), violation.getMessage()))
				.toList();
		return ResponseEntity.badRequest().body(ApiErrorResponse.of(
				HttpStatus.BAD_REQUEST.value(),
				HttpStatus.BAD_REQUEST.getReasonPhrase(),
				"Validation failed",
				request.getRequestURI(),
				fieldErrors));
	}

	@ExceptionHandler(TranscriptPayloadException.class)
	public ResponseEntity<ApiErrorResponse> handleTranscriptPayload(
			TranscriptPayloadException exception,
			HttpServletRequest request) {
		List<FieldViolation> fieldErrors = exception.fieldErrors().stream()
				.map(error -> new FieldViolation(error.field(), error.message()))
				.toList();
		return ResponseEntity.badRequest().body(ApiErrorResponse.of(
				HttpStatus.BAD_REQUEST.value(),
				HttpStatus.BAD_REQUEST.getReasonPhrase(),
				"Validation failed",
				request.getRequestURI(),
				fieldErrors));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiErrorResponse> handleUnreadable(
			HttpMessageNotReadableException exception,
			HttpServletRequest request) {
		log.debug("Rejected unreadable request body on {}", request.getRequestURI());
		return error(HttpStatus.BAD_REQUEST, "Request body is malformed or contains an invalid value", request);
	}

	@ExceptionHandler(EventConflictException.class)
	public ResponseEntity<ApiErrorResponse> handleConflict(
			EventConflictException exception,
			HttpServletRequest request) {
		log.warn("Event ingestion conflict on {}: {}", request.getRequestURI(), exception.getMessage());
		return error(HttpStatus.CONFLICT, exception.getMessage(), request);
	}

	@ExceptionHandler(SafetyDecisionConflictException.class)
	public ResponseEntity<ApiErrorResponse> handleSafetyConflict(
			SafetyDecisionConflictException exception,
			HttpServletRequest request) {
		log.warn("Safety decision conflict on {}: {}", request.getRequestURI(), exception.getMessage());
		return error(HttpStatus.CONFLICT, exception.getMessage(), request);
	}

	@ExceptionHandler(ExecutionConflictException.class)
	public ResponseEntity<ApiErrorResponse> handleExecutionConflict(
			ExecutionConflictException exception,
			HttpServletRequest request) {
		log.warn("Execution conflict on {}: {}", request.getRequestURI(), exception.getMessage());
		return error(HttpStatus.CONFLICT, exception.getMessage(), request);
	}

	@ExceptionHandler(DataAccessException.class)
	public ResponseEntity<ApiErrorResponse> handleDataAccess(
			DataAccessException exception,
			HttpServletRequest request) {
		log.error("Data access failure on {} ({})", request.getRequestURI(), exception.getMostSpecificCause().getClass().getSimpleName());
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", request);
	}

	@ExceptionHandler(TranscriptionClientException.class)
	public ResponseEntity<ApiErrorResponse> handleTranscriptionClient(
			TranscriptionClientException exception,
			HttpServletRequest request) {
		HttpStatus status = switch (exception.getErrorCode()) {
			case ENGINE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
			case TRANSCRIPTION_TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
			case DECODE_FAILED -> HttpStatus.UNPROCESSABLE_ENTITY;
			case EMPTY_TRANSCRIPT, TRANSCRIPTION_FAILED -> HttpStatus.BAD_GATEWAY;
		};
		return error(status, exception.getErrorCode().name(), request);
	}

	@ExceptionHandler(RecordingException.class)
	public ResponseEntity<ApiErrorResponse> handleRecording(
			RecordingException exception,
			HttpServletRequest request) {
		HttpStatus status = switch (exception.code()) {
			case INVALID_UPLOAD -> HttpStatus.BAD_REQUEST;
			case AUDIO_TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
			case RECORDING_NOT_FOUND -> HttpStatus.NOT_FOUND;
			case INVALID_STATE, UNASSIGNED_SEGMENTS, CONFIDENCE_UNAVAILABLE -> HttpStatus.CONFLICT;
			case INVALID_SPEAKER_ASSIGNMENT -> HttpStatus.BAD_REQUEST;
			case COMMIT_FAILED, TRANSCRIPTION_FAILED -> HttpStatus.BAD_GATEWAY;
		};
		return error(status, exception.code().name(), request);
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	public ResponseEntity<ApiErrorResponse> handleUploadTooLarge(HttpServletRequest request) {
		return error(HttpStatus.PAYLOAD_TOO_LARGE, "AUDIO_TOO_LARGE", request);
	}

	@ExceptionHandler(VerificationRequestException.class)
	public ResponseEntity<ApiErrorResponse> handleVerificationRequest(
			VerificationRequestException exception,
			HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<ApiErrorResponse> handleTypeMismatch(
			MethodArgumentTypeMismatchException exception,
			HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, "A path or query value has the wrong type", request);
	}

	@ExceptionHandler({NoResourceFoundException.class, VerificationNotFoundException.class})
	public ResponseEntity<ApiErrorResponse> handleNotFound(Exception exception, HttpServletRequest request) {
		return error(HttpStatus.NOT_FOUND, "Resource not found", request);
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(
			HttpRequestMethodNotSupportedException exception,
			HttpServletRequest request) {
		return error(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method is not supported", request);
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	public ResponseEntity<ApiErrorResponse> handleMediaType(
			HttpMediaTypeNotSupportedException exception,
			HttpServletRequest request) {
		return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Content-Type is not supported", request);
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception exception, HttpServletRequest request) {
		log.error("Unexpected error on {}", request.getRequestURI(), exception);
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", request);
	}

	private static ResponseEntity<ApiErrorResponse> error(
			HttpStatus status,
			String message,
			HttpServletRequest request) {
		return ResponseEntity.status(status).body(ApiErrorResponse.of(
				status.value(),
				status.getReasonPhrase(),
				message,
				request.getRequestURI()));
	}

}
