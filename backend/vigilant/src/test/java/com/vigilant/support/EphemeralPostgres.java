package com.vigilant.support;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Starts a throwaway PostgreSQL cluster for tests. JSONB equality and
 * {@code ON CONFLICT} need PostgreSQL, and this keeps the suite independent of Docker.
 */
public final class EphemeralPostgres {

	private static final EphemeralPostgres INSTANCE = start();

	private final Path dataDirectory;
	private final Path logFile;
	private final Path binDirectory;
	private final int port;

	private EphemeralPostgres(Path dataDirectory, Path logFile, Path binDirectory, int port) {
		this.dataDirectory = dataDirectory;
		this.logFile = logFile;
		this.binDirectory = binDirectory;
		this.port = port;
	}

	public static void register(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", INSTANCE::jdbcUrl);
		registry.add("spring.datasource.username", () -> "vigilant");
		registry.add("spring.datasource.password", () -> "");
		registry.add("spring.datasource.hikari.maximum-pool-size", () -> "32");
		registry.add("spring.jpa.show-sql", () -> "false");
		registry.add("logging.level.org.hibernate.SQL", () -> "warn");
	}

	private String jdbcUrl() {
		return "jdbc:postgresql://127.0.0.1:" + port + "/postgres?sslmode=disable";
	}

	private static EphemeralPostgres start() {
		Path binDirectory = postgresBin();
		Path dataDirectory = null;
		try {
			dataDirectory = Files.createTempDirectory("vigilant-pg-");
			Path logFile = dataDirectory.resolve("server.log");
			int port = freePort();
			run(binDirectory, "initdb",
					"-D", dataDirectory.toString(),
					"-U", "vigilant",
					"--auth=trust",
					"--encoding=UTF8",
					"--no-locale",
					"--no-sync",
					"--no-instructions");
			run(binDirectory, "pg_ctl",
					"-D", dataDirectory.toString(),
					"-l", logFile.toString(),
					"-w",
					"-t", "60",
					"-o", "-p " + port + " -h 127.0.0.1"
							+ " -c shared_buffers=16MB"
							+ " -c fsync=off"
							+ " -c synchronous_commit=off"
							+ " -c full_page_writes=off"
							+ " -c max_connections=100"
							+ " -c timezone=UTC",
					"start");
			EphemeralPostgres postgres = new EphemeralPostgres(dataDirectory, logFile, binDirectory, port);
			postgres.awaitConnections();
			Runtime.getRuntime().addShutdownHook(new Thread(postgres::stop, "vigilant-pg-stop"));
			System.out.println("Ephemeral PostgreSQL listening on 127.0.0.1:" + port);
			return postgres;
		}
		catch (RuntimeException | IOException exception) {
			if (dataDirectory != null) {
				stopQuietly(binDirectory, dataDirectory);
				deleteQuietly(dataDirectory);
			}
			throw new IllegalStateException("Could not start ephemeral PostgreSQL", exception);
		}
	}

	private void awaitConnections() {
		SQLException last = null;
		for (int attempt = 0; attempt < 40; attempt++) {
			try (Connection connection = DriverManager.getConnection(jdbcUrl(), "vigilant", "")) {
				return;
			}
			catch (SQLException exception) {
				last = exception;
				try {
					Thread.sleep(250);
				}
				catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("Interrupted while waiting for PostgreSQL", interrupted);
				}
			}
		}
		throw new IllegalStateException("PostgreSQL did not accept connections. Log: " + readLog(), last);
	}

	private void stop() {
		stopQuietly(binDirectory, dataDirectory);
		deleteQuietly(dataDirectory);
	}

	private static void stopQuietly(Path binDirectory, Path dataDirectory) {
		try {
			run(binDirectory, "pg_ctl", "-D", dataDirectory.toString(), "-w", "-t", "30", "-m", "fast", "stop");
		}
		catch (RuntimeException ignored) {
			try {
				run(binDirectory, "pg_ctl", "-D", dataDirectory.toString(), "-w", "-t", "30", "-m", "immediate", "stop");
			}
			catch (RuntimeException alsoIgnored) {
				// The JVM is exiting; leftover test data is removed on a best-effort basis.
			}
		}
	}

	private static void deleteQuietly(Path directory) {
		for (int attempt = 0; attempt < 5; attempt++) {
			try (Stream<Path> walk = Files.walk(directory)) {
				walk.sorted(Comparator.reverseOrder()).forEach(path -> {
					try {
						Files.deleteIfExists(path);
					}
					catch (IOException ignored) {
						// Retry below.
					}
				});
			}
			catch (IOException ignored) {
				// Retry below.
			}
			if (!Files.exists(directory)) {
				return;
			}
			try {
				Thread.sleep(200);
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	private String readLog() {
		try {
			return Files.readString(logFile);
		}
		catch (IOException exception) {
			return "(log unavailable)";
		}
	}

	private static void run(Path binDirectory, String executable, String... args) {
		String[] command = new String[args.length + 1];
		command[0] = executable(binDirectory, executable).toString();
		System.arraycopy(args, 0, command, 1, args.length);
		Path outputFile = null;
		try {
			outputFile = Files.createTempFile("vigilant-pg-cmd-", ".log");
			ProcessBuilder builder = new ProcessBuilder(command);
			isolatePostgresEnvironment(builder.environment(), findDataDirectory(args));
			builder.redirectErrorStream(true);
			builder.redirectOutput(outputFile.toFile());
			Process process = builder.start();
			boolean finished = process.waitFor(90, TimeUnit.SECONDS);
			String output = Files.readString(outputFile);
			if (!finished) {
				process.destroyForcibly();
				throw new IllegalStateException("Timed out running " + executable + System.lineSeparator() + output);
			}
			if (process.exitValue() != 0) {
				throw new IllegalStateException("Command failed (" + process.exitValue() + "): "
						+ String.join(" ", command) + System.lineSeparator() + output);
			}
		}
		catch (IOException exception) {
			throw new IllegalStateException("Could not run " + executable, exception);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while running " + executable, exception);
		}
		finally {
			if (outputFile != null) {
				try {
					Files.deleteIfExists(outputFile);
				}
				catch (IOException ignored) {
					// The command output is only needed when startup fails.
				}
			}
		}
	}

	private static void isolatePostgresEnvironment(Map<String, String> environment, String dataDirectory) {
		List<String> inherited = new ArrayList<>();
		for (String name : environment.keySet()) {
			if (name.startsWith("PG")) {
				inherited.add(name);
			}
		}
		inherited.forEach(environment::remove);
		if (!dataDirectory.isEmpty()) {
			environment.put("PGDATA", dataDirectory);
		}
	}

	private static String findDataDirectory(String[] args) {
		for (int index = 0; index < args.length - 1; index++) {
			if ("-D".equals(args[index])) {
				return args[index + 1];
			}
		}
		return "";
	}

	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	private static Path postgresBin() {
		String configured = System.getenv("POSTGRES_BIN");
		if (configured != null && !configured.isBlank() && hasInitDb(Path.of(configured))) {
			return Path.of(configured);
		}
		String pathEnv = System.getenv("PATH");
		if (pathEnv != null) {
			for (String entry : pathEnv.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
				if (!entry.isBlank() && hasInitDb(Path.of(entry))) {
					return Path.of(entry);
				}
			}
		}
		String programFiles = System.getenv("ProgramFiles");
		Path windowsRoot = Path.of(programFiles == null ? "C:\\Program Files" : programFiles, "PostgreSQL");
		if (Files.isDirectory(windowsRoot)) {
			try (Stream<Path> versions = Files.list(windowsRoot)) {
				return versions.filter(Files::isDirectory)
						.sorted(Comparator.comparing((Path versionDirectory) -> versionDirectory.getFileName().toString()).reversed())
						.map(version -> version.resolve("bin"))
						.filter(EphemeralPostgres::hasInitDb)
						.findFirst()
						.orElseThrow(EphemeralPostgres::missingBinaries);
			}
			catch (IOException exception) {
				throw missingBinaries();
			}
		}
		throw missingBinaries();
	}

	private static boolean hasInitDb(Path binDirectory) {
		return Files.isRegularFile(binDirectory.resolve("initdb.exe"))
				|| Files.isRegularFile(binDirectory.resolve("initdb"));
	}

	private static Path executable(Path binDirectory, String name) {
		Path windows = binDirectory.resolve(name + ".exe");
		if (Files.isRegularFile(windows)) {
			return windows;
		}
		Path unix = binDirectory.resolve(name);
		if (Files.isRegularFile(unix)) {
			return unix;
		}
		throw new IllegalStateException("Missing PostgreSQL executable " + name + " in " + binDirectory);
	}

	private static IllegalStateException missingBinaries() {
		String operatingSystem = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		return new IllegalStateException(
				"PostgreSQL binaries were not found. Set POSTGRES_BIN to the directory that contains initdb"
						+ (operatingSystem.contains("win") ? ".exe." : "."));
	}

}
