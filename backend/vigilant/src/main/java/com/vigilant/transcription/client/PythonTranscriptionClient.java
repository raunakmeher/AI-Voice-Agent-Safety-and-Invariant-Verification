package com.vigilant.transcription.client;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class PythonTranscriptionClient implements TranscriptionClient {

	private static final Logger logger = LoggerFactory.getLogger(PythonTranscriptionClient.class);
	private static final JsonMapper DIAGNOSTIC_JSON = JsonMapper.builder().build();
	private static final int MAX_DIAGNOSTIC_BYTES = 16 * 1024;

	private final RestClient client;

	public PythonTranscriptionClient(RestClient transcriptionRestClient) {
		this.client = transcriptionRestClient;
	}

	@Override
	public TranscriptionResult transcribe(byte[] audio, MediaType contentType) {
		if (audio == null || audio.length == 0) {
			throw new TranscriptionClientException(TranscriptionErrorCode.DECODE_FAILED);
		}
		MediaType partType = contentType == null ? MediaType.APPLICATION_OCTET_STREAM : contentType;
		ByteArrayResource resource = new ByteArrayResource(audio) {
			@Override
			public String getFilename() {
				return "audio.bin";
			}
		};
		MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
		HttpHeaders partHeaders = new HttpHeaders();
		partHeaders.setContentType(partType);
		parts.add("audio", new HttpEntity<>(resource, partHeaders));

		try {
			TranscriptionResult result = client.post()
					.uri("/internal/transcribe")
					.contentType(MediaType.MULTIPART_FORM_DATA)
					.body(parts)
					.retrieve()
					.onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
						int status = response.getStatusCode().value();
						logServiceError(status, response.getBody());
						if (status == 400 || status == 413 || status == 415) {
							throw new TranscriptionClientException(TranscriptionErrorCode.DECODE_FAILED);
						}
						if (status == 503) {
							throw new TranscriptionClientException(TranscriptionErrorCode.ENGINE_UNAVAILABLE);
						}
						throw new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_FAILED);
					})
					.body(TranscriptionResult.class);
			return validate(result);
		}
		catch (TranscriptionClientException exception) {
			throw exception;
		}
		catch (ResourceAccessException exception) {
			throw new TranscriptionClientException(containsTimeout(exception)
					? TranscriptionErrorCode.TRANSCRIPTION_TIMEOUT
					: TranscriptionErrorCode.ENGINE_UNAVAILABLE);
		}
		catch (RestClientException | IllegalArgumentException exception) {
			throw new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
	}

	private static void logServiceError(int status, java.io.InputStream bodyStream) {
		String body;
		try {
			body = new String(bodyStream.readNBytes(MAX_DIAGNOSTIC_BYTES), StandardCharsets.UTF_8);
		}
		catch (IOException exception) {
			logger.warn("Transcription service returned HTTP {} with an unreadable response body", status);
			return;
		}
		logger.warn("Transcription service returned HTTP {} responseBody={}", status, safeDiagnosticBody(body));
	}

	private static String safeDiagnosticBody(String body) {
		try {
			JsonNode root = DIAGNOSTIC_JSON.readTree(body);
			JsonNode detail = root.path("detail");
			if (!detail.isArray()) return "{\"detail\":\"<redacted>\"}";
			List<Map<String, Object>> safeErrors = new ArrayList<>();
			for (JsonNode error : detail) {
				Map<String, Object> safeError = new LinkedHashMap<>();
				List<String> location = new ArrayList<>();
				JsonNode loc = error.path("loc");
				if (loc.isArray()) {
					for (JsonNode part : loc) location.add(part.asString("?").substring(0, Math.min(64, part.asString("?").length())));
				}
				safeError.put("loc", location);
				String message = error.path("msg").asString("Invalid request");
				safeError.put("msg", message.substring(0, Math.min(160, message.length())));
				if (error.has("type")) safeError.put("type", error.path("type").asString("validation_error"));
				safeErrors.add(safeError);
			}
			return DIAGNOSTIC_JSON.writeValueAsString(Map.of("detail", safeErrors));
		}
		catch (Exception ignored) {
			// Never write an unparsed response body to logs; it may contain echoed request data.
			return "<non-JSON response body redacted>";
		}
	}

	private static TranscriptionResult validate(TranscriptionResult result) {
		if (result == null || blank(result.model()) || blank(result.provider()) || blank(result.language()) ||
				result.segments() == null) {
			throw new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
		if (result.languageProbability() != null && !inProbabilityRange(result.languageProbability())) {
			throw new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
		List<TranscriptionSegment> segments = result.segments();
		if (segments.isEmpty()) {
			throw new TranscriptionClientException(TranscriptionErrorCode.EMPTY_TRANSCRIPT);
		}
		long previousStart = -1;
		int previousIndex = -1;
		for (TranscriptionSegment segment : segments) {
			if (segment == null || segment.index() < 0 || segment.index() <= previousIndex ||
					segment.startMs() < 0 || segment.endMs() < segment.startMs() ||
					segment.startMs() < previousStart || segment.text() == null ||
					(segment.confidence() != null && !inProbabilityRange(segment.confidence()))) {
				throw new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_FAILED);
			}
			previousIndex = segment.index();
			previousStart = segment.startMs();
		}
		return result;
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

	private static boolean inProbabilityRange(double value) {
		return Double.isFinite(value) && value >= 0.0 && value <= 1.0;
	}

	private static boolean containsTimeout(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
				return true;
			}
		}
		return false;
	}
}
