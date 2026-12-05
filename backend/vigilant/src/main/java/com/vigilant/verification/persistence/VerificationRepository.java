package com.vigilant.verification.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.vigilant.verification.model.AuditStatus;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.TriggerSource;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class VerificationRepository {

	private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
	};

	private static final TypeReference<Map<String, Object>> OBJECTS = new TypeReference<>() {
	};

	private static final Set<String> METADATA_KEYS = Set.of(
			"category",
			"speaker",
			"start",
			"end",
			"toolName",
			"actionId",
			"executionId",
			"disclosureId",
			"policyVersion",
			"field",
			"understandingClaimed",
			"state");

	private static final Pattern SECRET_TEXT = Pattern.compile("(?s).*@.*|.*\\d{12,}.*");

	private static final String RUN_COLUMNS = """
			run_id, call_id, run_status, audit_status, started_at, completed_at, policy_version,
			verifiers_executed, pass_count, fail_count, warn_count, inconclusive_count,
			sequence_watermark, timeline_complete, trigger_source,
			CAST(decision_drivers AS text) AS decision_drivers_text
			""";

	private final JdbcClient jdbcClient;
	private final JsonMapper jsonMapper;

	public VerificationRepository(JdbcClient jdbcClient, JsonMapper jsonMapper) {
		this.jdbcClient = jdbcClient;
		this.jsonMapper = jsonMapper;
	}

	public StoredVerificationRun insert(
			UUID runId,
			UUID callId,
			AuditStatus auditStatus,
			String policyVersion,
			int verifiersExecuted,
			long sequenceWatermark,
			boolean timelineComplete,
			TriggerSource triggerSource,
			List<String> drivers,
			List<VerificationFinding> findings,
			Instant evaluatedAt) {
		int pass = count(findings, VerificationStatus.PASS);
		int fail = count(findings, VerificationStatus.FAIL);
		int warn = count(findings, VerificationStatus.WARN);
		int inconclusive = count(findings, VerificationStatus.INCONCLUSIVE);
		OffsetDateTime timestamp = evaluatedAt.atOffset(ZoneOffset.UTC);
		jdbcClient.sql("""
				INSERT INTO verification_runs (
				    run_id, call_id, run_status, audit_status, started_at, completed_at, policy_version,
				    verifiers_executed, pass_count, fail_count, warn_count, inconclusive_count,
				    sequence_watermark, timeline_complete, trigger_source, decision_drivers
				) VALUES (
				    :runId, :callId, 'COMPLETED', :auditStatus, :evaluatedAt, :evaluatedAt, :policyVersion,
				    :verifiersExecuted, :passCount, :failCount, :warnCount, :inconclusiveCount,
				    :sequenceWatermark, :timelineComplete, :triggerSource, CAST(:drivers AS jsonb)
				)
				""")
				.param("runId", runId)
				.param("callId", callId)
				.param("auditStatus", auditStatus.name())
				.param("evaluatedAt", timestamp)
				.param("policyVersion", policyVersion)
				.param("verifiersExecuted", verifiersExecuted)
				.param("passCount", pass)
				.param("failCount", fail)
				.param("warnCount", warn)
				.param("inconclusiveCount", inconclusive)
				.param("sequenceWatermark", sequenceWatermark)
				.param("timelineComplete", timelineComplete)
				.param("triggerSource", triggerSource.name())
				.param("drivers", jsonMapper.writeValueAsString(drivers))
				.update();
		for (VerificationFinding finding : findings) {
			insertFinding(runId, callId, finding, timestamp);
		}
		return findRun(runId).orElseThrow();
	}

	public Optional<StoredVerificationRun> findRun(UUID runId) {
		return jdbcClient.sql("SELECT " + RUN_COLUMNS + " FROM verification_runs WHERE run_id = :runId")
				.param("runId", runId)
				.query(this::mapRun)
				.optional();
	}

	public Optional<StoredVerificationRun> findAutomatic(UUID callId, long sequenceWatermark) {
		return jdbcClient.sql("SELECT " + RUN_COLUMNS + """
				 FROM verification_runs
				 WHERE call_id = :callId
				   AND sequence_watermark = :sequenceWatermark
				   AND trigger_source = 'AUTOMATIC'
				""")
				.param("callId", callId)
				.param("sequenceWatermark", sequenceWatermark)
				.query(this::mapRun)
				.optional();
	}

	public Optional<StoredVerificationRun> latest(UUID callId) {
		return jdbcClient.sql("SELECT " + RUN_COLUMNS + """
				 FROM verification_runs
				 WHERE call_id = :callId
				 ORDER BY completed_at DESC
				 LIMIT 1
				""")
				.param("callId", callId)
				.query(this::mapRun)
				.optional();
	}

	public List<StoredVerificationRun> history(UUID callId, int limit, int offset) {
		return jdbcClient.sql("SELECT " + RUN_COLUMNS + """
				 FROM verification_runs
				 WHERE call_id = :callId
				 ORDER BY completed_at DESC
				 LIMIT :limit OFFSET :offset
				""")
				.param("callId", callId)
				.param("limit", limit)
				.param("offset", offset)
				.query(this::mapRun)
				.list();
	}

	public long countRuns(UUID callId) {
		Long count = jdbcClient.sql("SELECT COUNT(*) FROM verification_runs WHERE call_id = :callId")
				.param("callId", callId)
				.query(Long.class)
				.single();
		return count == null ? 0L : count;
	}

	public List<StoredVerificationResult> results(UUID runId) {
		return jdbcClient.sql("""
				SELECT verification_id, run_id, call_id, verifier_name, category, status, severity,
				       reason_code, description,
				       CAST(evidence_event_ids AS text) AS evidence_text,
				       CAST(metadata AS text) AS metadata_text,
				       evaluated_at
				FROM verification_results
				WHERE run_id = :runId
				ORDER BY verifier_name, reason_code
				""")
				.param("runId", runId)
				.query(this::mapResult)
				.list();
	}

	private void insertFinding(UUID runId, UUID callId, VerificationFinding finding, OffsetDateTime evaluatedAt) {
		List<String> evidence = finding.evidenceEventIds().stream().map(UUID::toString).sorted().toList();
		String key = finding.reasonCode() + ":" + String.join(",", evidence) + ":" + Integer.toHexString(safeMetadata(finding.metadata()).hashCode());
		if (key.length() > 200) {
			key = key.substring(0, 200);
		}
		jdbcClient.sql("""
				INSERT INTO verification_results (
				    verification_id, run_id, call_id, verifier_name, category, status, severity,
				    reason_code, description, evidence_event_ids, metadata, evidence_key, evaluated_at
				) VALUES (
				    :verificationId, :runId, :callId, :verifierName, :category, :status, :severity,
				    :reasonCode, :description, CAST(:evidence AS jsonb), CAST(:metadata AS jsonb),
				    :evidenceKey, :evaluatedAt
				)
				""")
				.param("verificationId", UUID.randomUUID())
				.param("runId", runId)
				.param("callId", callId)
				.param("verifierName", finding.verifierName())
				.param("category", finding.category().name())
				.param("status", finding.status().name())
				.param("severity", finding.severity().name())
				.param("reasonCode", finding.reasonCode())
				.param("description", safeDescription(finding.description()))
				.param("evidence", jsonMapper.writeValueAsString(evidence))
				.param("metadata", jsonMapper.writeValueAsString(safeMetadata(finding.metadata())))
				.param("evidenceKey", key)
				.param("evaluatedAt", evaluatedAt)
				.update();
	}

	private StoredVerificationRun mapRun(ResultSet resultSet, int row) throws SQLException {
		return new StoredVerificationRun(
				resultSet.getObject("run_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getString("run_status"),
				AuditStatus.valueOf(resultSet.getString("audit_status")),
				instant(resultSet, "started_at"),
				instant(resultSet, "completed_at"),
				resultSet.getString("policy_version"),
				resultSet.getInt("verifiers_executed"),
				resultSet.getInt("pass_count"),
				resultSet.getInt("fail_count"),
				resultSet.getInt("warn_count"),
				resultSet.getInt("inconclusive_count"),
				resultSet.getLong("sequence_watermark"),
				resultSet.getBoolean("timeline_complete"),
				TriggerSource.valueOf(resultSet.getString("trigger_source")),
				jsonMapper.readValue(resultSet.getString("decision_drivers_text"), STRINGS));
	}

	private StoredVerificationResult mapResult(ResultSet resultSet, int row) throws SQLException {
		List<UUID> evidence = new ArrayList<>();
		for (String value : jsonMapper.readValue(resultSet.getString("evidence_text"), STRINGS)) {
			evidence.add(UUID.fromString(value));
		}
		return new StoredVerificationResult(
				resultSet.getObject("verification_id", UUID.class),
				resultSet.getObject("run_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getString("verifier_name"),
				VerificationCategory.valueOf(resultSet.getString("category")),
				VerificationStatus.valueOf(resultSet.getString("status")),
				Severity.valueOf(resultSet.getString("severity")),
				resultSet.getString("reason_code"),
				resultSet.getString("description"),
				List.copyOf(evidence),
				jsonMapper.readValue(resultSet.getString("metadata_text"), OBJECTS),
				instant(resultSet, "evaluated_at"));
	}

	private static Instant instant(ResultSet resultSet, String column) throws SQLException {
		OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private static int count(List<VerificationFinding> findings, VerificationStatus status) {
		return (int) findings.stream().filter(finding -> finding.status() == status).count();
	}

	private static String safeDescription(String description) {
		String value = description == null ? "" : description;
		if (SECRET_TEXT.matcher(value).matches()) {
			return "A verification rule matched. The sensitive value was omitted.";
		}
		return value.length() > 500 ? value.substring(0, 500) : value;
	}

	private static Map<String, Object> safeMetadata(Map<String, Object> metadata) {
		Map<String, Object> safe = new LinkedHashMap<>();
		metadata.forEach((key, value) -> {
			if (!METADATA_KEYS.contains(key) || value == null) {
				return;
			}
			if (value instanceof String text && SECRET_TEXT.matcher(text).matches()) {
				return;
			}
			if (value instanceof String || value instanceof Number || value instanceof Boolean) {
				safe.put(key, value);
			}
		});
		return safe;
	}

}
