package com.vigilant.transcription;

import java.util.Arrays;

/** Identifies media from its bytes; client filenames and multipart MIME values are ignored. */
public final class AudioSignatureValidator {

	private AudioSignatureValidator() {
	}

	public static String detect(byte[] header) {
		if (header.length >= 12 && ascii(header, 0, "RIFF") && ascii(header, 8, "WAVE")) return "audio/wav";
		if (header.length >= 4 && ascii(header, 0, "fLaC")) return "audio/flac";
		if (header.length >= 4 && ascii(header, 0, "OggS")) return "audio/ogg";
		if (header.length >= 4 && (header[0] & 0xff) == 0x1a && (header[1] & 0xff) == 0x45 &&
				(header[2] & 0xff) == 0xdf && (header[3] & 0xff) == 0xa3) return "audio/webm";
		if (header.length >= 12 && ascii(header, 4, "ftyp")) return "audio/mp4";
		if (header.length >= 3 && ascii(header, 0, "ID3")) return "audio/mpeg";
		if (header.length >= 2 && (header[0] & 0xff) == 0xff && (header[1] & 0xe0) == 0xe0 &&
				(header[1] & 0x06) != 0) return "audio/mpeg";
		return null;
	}

	private static boolean ascii(byte[] bytes, int offset, String value) {
		return Arrays.equals(Arrays.copyOfRange(bytes, offset, offset + value.length()),
				value.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
	}
}
