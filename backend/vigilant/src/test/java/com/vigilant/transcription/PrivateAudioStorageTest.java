package com.vigilant.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

class PrivateAudioStorageTest {

	@TempDir
	Path directory;

	@Test
	void storesGeneratedOpaqueFilenameAndContentHash() throws Exception {
		RecordingProperties settings = settings(1024);
		PrivateAudioStorage storage = new PrivateAudioStorage(settings);
		byte[] wav = wav();
		StoredAudio stored = storage.store(new ByteArrayInputStream(wav));
		assertThat(stored.mediaType()).isEqualTo("audio/wav");
		assertThat(stored.byteSize()).isEqualTo(wav.length);
		assertThat(stored.path().getFileName().toString()).isEqualTo(stored.mediaId() + ".audio");
		assertThat(Files.readAllBytes(stored.path())).isEqualTo(wav);
		assertThat(stored.sha256()).hasSize(64);
		storage.delete(stored.mediaId());
		assertThat(Files.exists(stored.path())).isFalse();
	}

	@Test
	void rejectsBadSignaturesAndRemovesTemporaryFiles() throws Exception {
		PrivateAudioStorage storage = new PrivateAudioStorage(settings(1024));
		assertThatThrownBy(() -> storage.store(new ByteArrayInputStream("not audio".getBytes())))
				.isInstanceOf(RecordingException.class)
				.satisfies(error -> assertThat(((RecordingException) error).code()).isEqualTo(RecordingErrorCode.INVALID_UPLOAD));
		try (var files = Files.list(directory)) {
			assertThat(files).isEmpty();
		}
	}

	@Test
	void rejectsOversizedContentBeforeMovingIntoPrivateStorage() throws Exception {
		PrivateAudioStorage storage = new PrivateAudioStorage(settings(15));
		assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(wav())))
				.isInstanceOf(RecordingException.class)
				.satisfies(error -> assertThat(((RecordingException) error).code()).isEqualTo(RecordingErrorCode.AUDIO_TOO_LARGE));
		try (var files = Files.list(directory)) {
			assertThat(files).isEmpty();
		}
	}

	@Test
	void detectsSupportedContainerSignaturesFromContent() {
		assertThat(AudioSignatureValidator.detect(new byte[] {'f', 'L', 'a', 'C'})).isEqualTo("audio/flac");
		assertThat(AudioSignatureValidator.detect(new byte[] {'O', 'g', 'g', 'S'})).isEqualTo("audio/ogg");
		assertThat(AudioSignatureValidator.detect(new byte[] {0x1a, 0x45, (byte) 0xdf, (byte) 0xa3})).isEqualTo("audio/webm");
		byte[] mp4 = new byte[12];
		System.arraycopy("ftyp".getBytes(), 0, mp4, 4, 4);
		assertThat(AudioSignatureValidator.detect(mp4)).isEqualTo("audio/mp4");
		assertThat(AudioSignatureValidator.detect(new byte[] {'I', 'D', '3'})).isEqualTo("audio/mpeg");
	}

	private RecordingProperties settings(long maxBytes) {
		RecordingProperties settings = new RecordingProperties();
		settings.setStorageDirectory(directory);
		settings.setMaxUploadSize(DataSize.ofBytes(maxBytes));
		return settings;
	}

	private static byte[] wav() {
		byte[] bytes = new byte[16];
		System.arraycopy("RIFF".getBytes(), 0, bytes, 0, 4);
		System.arraycopy("WAVE".getBytes(), 0, bytes, 8, 4);
		return bytes;
	}
}
