package com.vigilant.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.util.unit.DataSize;

import com.vigilant.transcription.client.TranscriptionClient;
import com.vigilant.transcription.client.TranscriptionClientException;
import com.vigilant.transcription.client.TranscriptionErrorCode;
import com.vigilant.transcription.client.TranscriptionResult;
import com.vigilant.transcription.client.TranscriptionSegment;

@ExtendWith(MockitoExtension.class)
class TranscriptionWorkerTest {

	@TempDir Path directory;
	@Mock TranscriptionService service;
	@Mock TranscriptionClient client;
	private RecordingProperties properties;
	private PrivateAudioStorage storage;
	private TranscriptionWorker worker;
	private TranscriptionJob job;

	@BeforeEach
	void setUp() {
		properties = new RecordingProperties();
		properties.setStorageDirectory(directory);
		properties.setMaxUploadSize(DataSize.ofBytes(1024));
		storage = new PrivateAudioStorage(properties);
		worker = new TranscriptionWorker(service, storage, client, properties);
		UUID jobId = UUID.randomUUID();
		UUID mediaId = UUID.randomUUID();
		job = new TranscriptionJob(jobId, UUID.randomUUID(), "customer", mediaId, "a".repeat(64),
				4, "audio/wav", TranscriptionStatus.TRANSCRIBING, null, null, null, null, null,
				1, null, Instant.now(), Instant.now(), Instant.now(), Instant.now());
		when(service.claimNext(any(Duration.class))).thenReturn(Optional.of(job));
	}

	@Test
	void transcribesStoresSegmentsAndDeletesAudioAfterSuccess() throws Exception {
		Path path = audioFile();
		when(client.transcribe(any(byte[].class), eq(MediaType.parseMediaType("audio/wav"))))
				.thenReturn(new TranscriptionResult("small", "faster-whisper", "en", 0.98,
						List.of(new TranscriptionSegment(0, 0, 400, "recognized", 0.82))));
		assertThat(worker.processOne()).isTrue();
		verify(service).completeTranscription(eq(job.jobId()), eq("small"), eq("faster-whisper"), eq("en"),
				eq(new BigDecimal("0.98")), anyList());
		assertThat(Files.exists(path)).isFalse();
	}

	@Test
	void retriesTransientServiceFailureWithinConfiguredLimitAndKeepsAudio() throws Exception {
		Path path = audioFile();
		doThrow(new TranscriptionClientException(TranscriptionErrorCode.ENGINE_UNAVAILABLE))
				.when(client).transcribe(any(byte[].class), any(MediaType.class));
		worker.processOne();
		verify(service).failOrRetry(eq(job.jobId()), eq("ENGINE_UNAVAILABLE"), eq(true), any(Instant.class));
		assertThat(Files.exists(path)).isTrue();
	}

	@Test
	void terminalTransientFailureDeletesAudioWithoutRetry() throws Exception {
		Path path = audioFile();
		properties.setMaxAttempts(1);
		doThrow(new TranscriptionClientException(TranscriptionErrorCode.TRANSCRIPTION_TIMEOUT))
				.when(client).transcribe(any(byte[].class), any(MediaType.class));
		worker.processOne();
		verify(service).failOrRetry(eq(job.jobId()), eq("TRANSCRIPTION_TIMEOUT"), eq(false), any(Instant.class));
		assertThat(Files.exists(path)).isFalse();
	}

	@Test
	void missingAudioFailsPermanentlyWithoutCallingEngine() {
		worker.processOne();
		verify(client, never()).transcribe(any(byte[].class), any(MediaType.class));
		verify(service).failOrRetry(eq(job.jobId()), eq("DECODE_FAILED"), eq(false), any(Instant.class));
	}

	private Path audioFile() throws Exception {
		Path path = storage.resolve(job.mediaId());
		Files.write(path, new byte[] {'R', 'I', 'F', 'F'});
		return path;
	}
}
