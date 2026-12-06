package com.vigilant.transcription;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import com.vigilant.support.PostgresIntegrationSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RecordingApiIntegrationTest extends PostgresIntegrationSupport {

	@LocalServerPort private int port;
	@Autowired private JdbcClient jdbc;
	@Autowired private PrivateAudioStorage storage;
	@Autowired private JsonMapper jsonMapper;
	@Autowired private TranscriptionService transcriptions;
	@Autowired private TranscriptionRepository repository;
	private RestClient client;
	private UUID mediaId;

	@BeforeEach
	void setUp() {
		client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
	}

	@AfterEach
	void cleanAudio() {
		if (mediaId != null) storage.delete(mediaId);
	}

	@Test
	void uploadCreatesJobAndDuplicateReturnsSameJobWithoutKeepingSecondFile() throws Exception {
		UUID callId = UUID.randomUUID();
		var first = upload(wav(), callId);
		JsonNode firstJson = jsonMapper.readTree(first.body());
		mediaId = UUID.fromString(firstJson.path("mediaId").asString());
		assertThat(first.status()).isEqualTo(202);
		assertThat(firstJson.path("status").asString()).isEqualTo("QUEUED");
		var duplicate = upload(wav(), callId);
		JsonNode duplicateJson = jsonMapper.readTree(duplicate.body());
		assertThat(duplicate.status()).isEqualTo(200);
		assertThat(duplicateJson.path("jobId").asString()).isEqualTo(firstJson.path("jobId").asString());
		assertThat(duplicateJson.path("mediaId").asString()).isEqualTo(mediaId.toString());
		assertThat(storage.resolve(mediaId)).exists();
		var details = client.get().uri("/api/v1/recordings/{jobId}", firstJson.path("jobId").asString())
				.retrieve().body(String.class);
		assertThat(details).contains("QUEUED", callId.toString());
	}

	@Test
	void sameAudioForDifferentCallCreatesSeparateJobsAndInvalidBytesAreRejected() throws Exception {
		UUID callOne = UUID.randomUUID();
		UUID callTwo = UUID.randomUUID();
		var first = upload(wav(), callOne);
		JsonNode firstJson = jsonMapper.readTree(first.body());
		mediaId = UUID.fromString(firstJson.path("mediaId").asString());
		var second = upload(wav(), callTwo);
		JsonNode secondJson = jsonMapper.readTree(second.body());
		assertThat(secondJson.path("jobId").asString()).isNotEqualTo(firstJson.path("jobId").asString());
		assertThat(jdbc.sql("SELECT COUNT(*) FROM transcription_jobs WHERE call_id IN (:callOne, :callTwo)")
				.param("callOne", callOne).param("callTwo", callTwo).query(Long.class).single()).isEqualTo(2L);
		var invalid = upload("not audio".getBytes(), UUID.randomUUID());
		assertThat(invalid.status()).isEqualTo(400);
		assertThat(invalid.body()).contains("INVALID_UPLOAD").doesNotContain("C:\\", "decoder", "exception");
	}

	@Test
	void speakerAssignmentAndCommitEndpointsRequireHumanAssignmentAndReturnCommittedCall() throws Exception {
		UUID jobId = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		transcriptions.createOrFind(new NewTranscriptionJob(jobId, callId, "customer-api", UUID.randomUUID(),
				UUID.randomUUID().toString().replace("-", "").repeat(2), 20, "audio/wav", null, null));
		jdbc.sql("UPDATE transcription_jobs SET status = 'TRANSCRIBING' WHERE job_id = :jobId")
				.param("jobId", jobId).update();
		transcriptions.completeTranscription(jobId, "small", "faster-whisper", "en", new BigDecimal("0.98"),
				List.of(new NewTranscriptSegment(UUID.randomUUID(), jobId, 0, 0, 400, "hello",
						new BigDecimal("0.82"), null, null, null)));
		UUID segmentId = transcriptions.findSegments(jobId).getFirst().segmentId();
		String assigned = client.put().uri("/api/v1/recordings/{jobId}/speakers", jobId)
				.contentType(MediaType.APPLICATION_JSON)
				.body(List.of(Map.of("segmentId", segmentId, "speaker", "CUSTOMER")))
				.retrieve().body(String.class);
		assertThat(assigned).contains("CUSTOMER", segmentId.toString());
		String committed = client.post().uri("/api/v1/recordings/{jobId}/commit", jobId)
				.retrieve().body(String.class);
		assertThat(committed).contains("COMMITTED", callId.toString());
		assertThat(transcriptions.findById(jobId).orElseThrow().status()).isEqualTo(TranscriptionStatus.COMMITTED);
	}

	private HttpResult upload(byte[] bytes, UUID callId) throws IOException {
		MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
		ByteArrayResource resource = new ByteArrayResource(bytes) {
			@Override public String getFilename() { return "capture.wav"; }
		};
		HttpHeaders fileHeaders = new HttpHeaders();
		fileHeaders.setContentType(MediaType.parseMediaType("text/plain"));
		parts.add("file", new HttpEntity<>(resource, fileHeaders));
		parts.add("customerReference", "customer-6.2");
		parts.add("callId", callId.toString());
		try {
			var response = client.post().uri("/api/v1/recordings").contentType(MediaType.MULTIPART_FORM_DATA)
					.body(parts).retrieve().toEntity(String.class);
			return new HttpResult(response.getStatusCode().value(), response.getBody());
		}
		catch (org.springframework.web.client.RestClientResponseException exception) {
			return new HttpResult(exception.getStatusCode().value(), exception.getResponseBodyAsString());
		}
	}

	private static byte[] wav() {
		byte[] bytes = new byte[16];
		System.arraycopy("RIFF".getBytes(), 0, bytes, 0, 4);
		System.arraycopy("WAVE".getBytes(), 0, bytes, 8, 4);
		return bytes;
	}

	private record HttpResult(int status, String body) { }
}
