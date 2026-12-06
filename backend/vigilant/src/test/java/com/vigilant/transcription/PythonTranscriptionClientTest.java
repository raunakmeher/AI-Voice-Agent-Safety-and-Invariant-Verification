package com.vigilant.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.slf4j.LoggerFactory;

import com.vigilant.transcription.client.PythonTranscriptionClient;
import com.vigilant.transcription.client.TranscriptionClientException;
import com.vigilant.transcription.client.TranscriptionErrorCode;
import com.vigilant.transcription.client.TranscriptionResult;

class PythonTranscriptionClientTest {

	private static final String SUCCESS = """
			{"model":"small","provider":"faster-whisper","language":"en","languageProbability":0.98,
			 "segments":[
			   {"index":0,"startMs":0,"endMs":1200,"text":" Hello","confidence":0.82},
			   {"index":1,"startMs":1200,"endMs":2100,"text":" there.","confidence":null}]}
			""";

	@Test
	void sendsMultipartAudioAndMapsTypedResponse() throws Exception {
		AtomicReference<String> request = new AtomicReference<>();
		try (Stub stub = new Stub(200, SUCCESS, 0, request)) {
			TranscriptionResult result = client(stub, Duration.ofSeconds(2))
					.transcribe(new byte[] {1, 2, 3, 4}, MediaType.parseMediaType("audio/wav"));
			assertThat(result.model()).isEqualTo("small");
			assertThat(result.provider()).isEqualTo("faster-whisper");
			assertThat(result.language()).isEqualTo("en");
			assertThat(result.languageProbability()).isEqualTo(0.98);
			assertThat(result.segments()).hasSize(2);
			assertThat(result.segments().get(0).text()).isEqualTo(" Hello");
			assertThat(result.segments().get(0).confidence()).isEqualTo(0.82);
			assertThat(result.segments().get(1).confidence()).isNull();
			assertThat(request.get()).contains("multipart/form-data", "name=\"audio\"", "filename=\"audio.bin\"", "audio/wav");
			assertThat(request.get()).contains(new String(new byte[] {1, 2, 3, 4}, StandardCharsets.ISO_8859_1));
			String[] wire = request.get().split("\\n", 3);
			assertThat(wire[0]).isEqualTo("HTTP/1.1");
			assertThat(wire[1]).contains("multipart/form-data;boundary=").doesNotContain("upgrade=h2c");
			String boundary = wire[1].substring(wire[1].indexOf("boundary=") + "boundary=".length())
					.split(";", 2)[0].replace("\"", "");
			assertThat(wire[2]).startsWith("--" + boundary + "\r\n")
					.contains("Content-Disposition: form-data; name=\"audio\"; filename=\"audio.bin\"")
					.contains("Content-Type: audio/wav")
					.endsWith("--" + boundary + "--\r\n");
		}
	}

	@Test
	void javaClientMultipartInteroperatesWithFastApiWhenInteropServerIsEnabled() {
		String baseUrl = System.getenv("VIGILANT_TRANSCRIPTION_INTEROP_URL");
		assumeTrue(baseUrl != null && !baseUrl.isBlank(), "start tests/interop_server.py and set VIGILANT_TRANSCRIPTION_INTEROP_URL");
		TranscriptionResult result = client(URI.create(baseUrl), Duration.ofSeconds(5))
				.transcribe(validWav(), MediaType.parseMediaType("audio/wav"));
		assertThat(result.language()).isEqualTo("en");
		assertThat(result.segments()).hasSize(1);
		assertThat(result.segments().getFirst().text()).isEqualTo("Java multipart reached FastAPI");
	}

	@Test
	void classifiesConnectionRefusalWithoutLeakingAddress() throws Exception {
		Stub stub = new Stub(200, SUCCESS, 0, null);
		int port = stub.port();
		stub.close();
		assertThatThrownBy(() -> client(URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(1))
				.transcribe(new byte[] {1}, MediaType.APPLICATION_OCTET_STREAM))
				.isInstanceOf(TranscriptionClientException.class)
				.satisfies(exception -> assertSafe((TranscriptionClientException) exception,
						TranscriptionErrorCode.ENGINE_UNAVAILABLE));
	}

	@Test
	void classifiesRequestTimeout() throws Exception {
		try (Stub stub = new Stub(200, SUCCESS, 400, null)) {
			assertFailure(client(stub, Duration.ofMillis(100)), TranscriptionErrorCode.TRANSCRIPTION_TIMEOUT);
		}
	}

	@Test
	void classifiesPythonDecodeAndUnavailableResponses() throws Exception {
		try (Stub badAudio = new Stub(400, "{\"detail\":\"decoder failed at C:\\\\private\\\\audio.wav\"}", 0, null)) {
			assertFailure(client(badAudio, Duration.ofSeconds(2)), TranscriptionErrorCode.DECODE_FAILED);
		}
		try (Stub unavailable = new Stub(503, "internal traceback C:\\\\secret\\\\", 0, null)) {
			assertFailure(client(unavailable, Duration.ofSeconds(2)), TranscriptionErrorCode.ENGINE_UNAVAILABLE);
		}
		try (Stub failed = new Stub(500, "internal traceback C:\\\\secret\\\\", 0, null)) {
			assertFailure(client(failed, Duration.ofSeconds(2)), TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
	}

	@Test
	void classifiesFastApiRequestValidation422AsTranscriptionFailureNotDecodeFailure() throws Exception {
		try (Stub missingAudio = new Stub(422,
				"{\"detail\":[{\"loc\":[\"body\",\"audio\"],\"msg\":\"Field required\",\"input\":\"C:\\\\private\\\\sensitive.wav\"}]}",
				0, null)) {
			Logger logger = (Logger) LoggerFactory.getLogger(PythonTranscriptionClient.class);
			ListAppender<ILoggingEvent> appender = new ListAppender<>();
			appender.start();
			logger.addAppender(appender);
			try {
				assertFailure(client(missingAudio, Duration.ofSeconds(2)), TranscriptionErrorCode.TRANSCRIPTION_FAILED);
				String logged = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
						.reduce("", (left, right) -> left + right);
				assertThat(logged).contains("HTTP 422", "body", "audio", "Field required");
				assertThat(logged).doesNotContain("sensitive.wav", "C:\\private");
			}
			finally {
				logger.detachAppender(appender);
			}
		}
	}

	@Test
	void classifiesMalformedJsonAndInvalidSegmentValues() throws Exception {
		try (Stub malformed = new Stub(200, "{not-json", 0, null)) {
			assertFailure(client(malformed, Duration.ofSeconds(2)), TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
		try (Stub negativeTimestamp = new Stub(200, responseWithSegment("-1", "120", "0.5"), 0, null)) {
			assertFailure(client(negativeTimestamp, Duration.ofSeconds(2)), TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
		try (Stub reversedTimestamp = new Stub(200, responseWithSegment("120", "100", "0.5"), 0, null)) {
			assertFailure(client(reversedTimestamp, Duration.ofSeconds(2)), TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
		try (Stub invalidConfidence = new Stub(200, responseWithSegment("0", "120", "1.2"), 0, null)) {
			assertFailure(client(invalidConfidence, Duration.ofSeconds(2)), TranscriptionErrorCode.TRANSCRIPTION_FAILED);
		}
	}

	@Test
	void emptySegmentsHaveStableErrorCode() throws Exception {
		try (Stub stub = new Stub(200,
				"{\"model\":\"small\",\"provider\":\"faster-whisper\",\"language\":\"en\",\"languageProbability\":null,\"segments\":[]}",
				0, null)) {
			assertFailure(client(stub, Duration.ofSeconds(2)), TranscriptionErrorCode.EMPTY_TRANSCRIPT);
		}
	}

	@Test
	void safeExceptionMessageDoesNotContainServiceDetailsOrFilesystemPath() {
		TranscriptionClientException exception = new TranscriptionClientException(TranscriptionErrorCode.ENGINE_UNAVAILABLE);
		assertSafe(exception, TranscriptionErrorCode.ENGINE_UNAVAILABLE);
	}

	private static String responseWithSegment(String start, String end, String confidence) {
		return "{\"model\":\"small\",\"provider\":\"faster-whisper\",\"language\":\"en\","
				+ "\"languageProbability\":0.5,\"segments\":[{\"index\":0,\"startMs\":" + start
				+ ",\"endMs\":" + end + ",\"text\":\"x\",\"confidence\":" + confidence + "}]}";
	}

	private static byte[] validWav() {
		int sampleRate = 16_000;
		byte[] pcm = new byte[3_200];
		ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
		header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		header.putInt(36 + pcm.length);
		header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
		header.putInt(16);
		header.putShort((short) 1);
		header.putShort((short) 1);
		header.putInt(sampleRate);
		header.putInt(sampleRate * 2);
		header.putShort((short) 2);
		header.putShort((short) 16);
		header.put("data".getBytes(StandardCharsets.US_ASCII));
		header.putInt(pcm.length);
		byte[] wav = new byte[header.capacity() + pcm.length];
		System.arraycopy(header.array(), 0, wav, 0, header.capacity());
		System.arraycopy(pcm, 0, wav, header.capacity(), pcm.length);
		return wav;
	}

	private static void assertFailure(PythonTranscriptionClient client, TranscriptionErrorCode expected) {
		assertThatThrownBy(() -> client.transcribe(new byte[] {1, 2}, MediaType.APPLICATION_OCTET_STREAM))
				.isInstanceOf(TranscriptionClientException.class)
				.satisfies(exception -> assertSafe((TranscriptionClientException) exception, expected));
	}

	private static void assertSafe(TranscriptionClientException exception, TranscriptionErrorCode expected) {
		assertThat(exception.getErrorCode()).isEqualTo(expected);
		assertThat(exception.getMessage()).isEqualTo(expected.name());
		assertThat(exception.getMessage()).doesNotContain("C:\\", "traceback", "decoder", "localhost", "127.0.0.1");
	}

	private static PythonTranscriptionClient client(Stub stub, Duration timeout) {
		return client(URI.create("http://127.0.0.1:" + stub.port()), timeout);
	}

	private static PythonTranscriptionClient client(URI baseUrl, Duration timeout) {
		HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(timeout).build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
		factory.setReadTimeout(timeout);
		RestClient restClient = RestClient.builder().baseUrl(baseUrl.toString()).requestFactory(factory).build();
		return new PythonTranscriptionClient(restClient);
	}

	private static final class Stub implements AutoCloseable {
		private final HttpServer server;

		Stub(int status, String response, long delayMs, AtomicReference<String> request) throws IOException {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/internal/transcribe", exchange -> {
				byte[] requestBytes = exchange.getRequestBody().readAllBytes();
				if (request != null) {
					request.set(exchange.getProtocol() + "\n" + exchange.getRequestHeaders().getFirst("Content-Type") + ";upgrade="
							+ exchange.getRequestHeaders().getFirst("Upgrade") + ";content-length="
							+ exchange.getRequestHeaders().getFirst("Content-Length") + ";transfer-encoding="
							+ exchange.getRequestHeaders().getFirst("Transfer-Encoding") + "\n"
							+ new String(requestBytes, StandardCharsets.ISO_8859_1));
				}
				if (delayMs > 0) {
					try {
						Thread.sleep(delayMs);
					}
					catch (InterruptedException exception) {
						Thread.currentThread().interrupt();
					}
				}
				byte[] body = response.getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set("Content-Type", "application/json");
				try {
					exchange.sendResponseHeaders(status, body.length);
					exchange.getResponseBody().write(body);
				}
				catch (IOException ignored) {
					// Client may have timed out while this stub was waiting.
				}
				finally {
					exchange.close();
				}
			});
			server.start();
		}

		int port() {
			return server.getAddress().getPort();
		}

		@Override
		public void close() {
			server.stop(0);
		}
	}
}
