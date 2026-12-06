package com.vigilant.transcription;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.DirectoryStream;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

@Component
public class PrivateAudioStorage {

	private final RecordingProperties properties;

	public PrivateAudioStorage(RecordingProperties properties) {
		properties.validate();
		this.properties = properties;
	}

	public StoredAudio store(InputStream input) {
		Path temp = null;
		Path target = null;
		try {
			Path root = root();
			temp = Files.createTempFile(root, ".upload-", ".part");
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] prefix = new byte[16];
			int prefixSize = 0;
			long total = 0;
			try (DigestInputStream source = new DigestInputStream(input, digest);
					var output = Files.newOutputStream(temp)) {
				byte[] buffer = new byte[16 * 1024];
				int count;
				while ((count = source.read(buffer)) >= 0) {
					if (count == 0) continue;
					total += count;
					if (total > properties.getMaxUploadSize().toBytes()) {
						throw new RecordingException(RecordingErrorCode.AUDIO_TOO_LARGE);
					}
					int copy = Math.min(count, prefix.length - prefixSize);
					if (copy > 0) {
						System.arraycopy(buffer, 0, prefix, prefixSize, copy);
						prefixSize += copy;
					}
					output.write(buffer, 0, count);
				}
			}
			if (total == 0) throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
			String mediaType = AudioSignatureValidator.detect(java.util.Arrays.copyOf(prefix, prefixSize));
			if (mediaType == null) throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
			UUID mediaId = UUID.randomUUID();
			target = root.resolve(mediaId + ".audio").normalize();
			if (!target.startsWith(root)) throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
			try {
				Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException exception) {
				Files.move(temp, target);
			}
			return new StoredAudio(mediaId, target, total, HexFormat.of().formatHex(digest.digest()), mediaType);
		}
		catch (RecordingException exception) {
			deleteQuietly(temp);
			throw exception;
		}
		catch (IOException | NoSuchAlgorithmException exception) {
			deleteQuietly(temp);
			deleteQuietly(target);
			throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
		}
	}

	public Path resolve(UUID mediaId) {
		Path root = root();
		Path file = root.resolve(mediaId + ".audio").normalize();
		if (!file.startsWith(root)) throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
		return file;
	}

	public void delete(UUID mediaId) {
		deleteQuietly(resolve(mediaId));
	}

	public List<UUID> storedMediaIds() {
		List<UUID> ids = new ArrayList<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(root(), "*.audio")) {
			for (Path file : files) {
				String name = file.getFileName().toString();
				try { ids.add(UUID.fromString(name.substring(0, name.length() - ".audio".length()))); }
				catch (IllegalArgumentException ignored) { /* Ignore files not created by this service. */ }
			}
			return List.copyOf(ids);
		}
		catch (IOException exception) {
			return List.of();
		}
	}

	public void removeExpiredOrphans(java.util.Set<UUID> knownMediaIds, Instant modifiedBefore) {
		try (DirectoryStream<Path> files = Files.newDirectoryStream(root())) {
			for (Path file : files) {
				String name = file.getFileName().toString();
				try {
					if (name.endsWith(".audio")) {
						UUID mediaId = UUID.fromString(name.substring(0, name.length() - 6));
						if (!knownMediaIds.contains(mediaId) && Files.getLastModifiedTime(file).toInstant().isBefore(modifiedBefore)) {
							deleteQuietly(file);
						}
					}
					else if (name.startsWith(".upload-") && name.endsWith(".part") &&
							Files.getLastModifiedTime(file).toInstant().isBefore(modifiedBefore)) {
						deleteQuietly(file);
					}
				}
				catch (IllegalArgumentException ignored) { /* Ignore unrelated files. */ }
				catch (IOException ignored) { /* A later sweep can retry cleanup. */ }
			}
		}
		catch (IOException | RecordingException ignored) {
			// Cleanup is best-effort; it must not interrupt job processing or expose filesystem details.
		}
	}

	private Path root() {
		try {
			Files.createDirectories(properties.getStorageDirectory());
			return properties.getStorageDirectory().toRealPath();
		}
		catch (IOException exception) {
			throw new RecordingException(RecordingErrorCode.INVALID_UPLOAD);
		}
	}

	private static void deleteQuietly(Path path) {
		if (path == null) return;
		try { Files.deleteIfExists(path); }
		catch (IOException ignored) { /* Best-effort private-file cleanup. */ }
	}
}
