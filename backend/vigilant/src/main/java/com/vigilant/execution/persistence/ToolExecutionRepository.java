package com.vigilant.execution.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.vigilant.execution.ExecutionConflictException;
import com.vigilant.execution.ExecutionReason;
import com.vigilant.execution.ExecutionState;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class ToolExecutionRepository {

	private static final TypeReference<List<String>> SCOPE_LIST = new TypeReference<>() {
	};

	private static final String INSERT_SQL = """
			INSERT INTO tool_executions (
			    execution_id, call_id, action_id, tool_name, arguments, customer_reference,
			    state, reason, required_scopes, missing_scopes, sequence_watermark,
			    result_ref, outcome_code, evidence_event_id, completed_at
			) VALUES (
			    :executionId, :callId, :actionId, :toolName, CAST(:arguments AS jsonb), :customerReference,
			    :state, :reason, CAST(:requiredScopes AS jsonb), CAST(:missingScopes AS jsonb), :sequenceWatermark,
			    :resultRef, :outcomeCode, :evidenceEventId, :completedAt
			)
			ON CONFLICT DO NOTHING
			RETURNING execution_id, call_id, action_id, tool_name,
			          CAST(arguments AS text) AS arguments_text, customer_reference,
			          state, reason,
			          CAST(required_scopes AS text) AS required_scopes_text,
			          CAST(missing_scopes AS text) AS missing_scopes_text,
			          sequence_watermark, result_ref, outcome_code, evidence_event_id,
			          created_at, completed_at
			""";

	private static final String FIND_BY_ID_SQL = """
			SELECT execution_id, call_id, action_id, tool_name,
			       CAST(arguments AS text) AS arguments_text, customer_reference,
			       state, reason,
			       CAST(required_scopes AS text) AS required_scopes_text,
			       CAST(missing_scopes AS text) AS missing_scopes_text,
			       sequence_watermark, result_ref, outcome_code, evidence_event_id,
			       created_at, completed_at
			FROM tool_executions
			WHERE execution_id = :executionId
			""";

	private static final String FIND_ACTIVE_ACTION_SQL = """
			SELECT execution_id, call_id, action_id, tool_name,
			       CAST(arguments AS text) AS arguments_text, customer_reference,
			       state, reason,
			       CAST(required_scopes AS text) AS required_scopes_text,
			       CAST(missing_scopes AS text) AS missing_scopes_text,
			       sequence_watermark, result_ref, outcome_code, evidence_event_id,
			       created_at, completed_at
			FROM tool_executions
			WHERE call_id = :callId
			  AND action_id = :actionId
			  AND state <> 'DENIED'
			""";

	private static final String COMPLETE_SQL = """
			UPDATE tool_executions
			SET state = :state,
			    reason = :reason,
			    result_ref = :resultRef,
			    outcome_code = :outcomeCode,
			    evidence_event_id = :evidenceEventId,
			    completed_at = CURRENT_TIMESTAMP
			WHERE execution_id = :executionId
			  AND state = 'EXECUTING'
			""";

	private final JdbcClient jdbcClient;
	private final JsonMapper jsonMapper;

	public ToolExecutionRepository(JdbcClient jdbcClient, JsonMapper jsonMapper) {
		this.jdbcClient = jdbcClient;
		this.jsonMapper = jsonMapper;
	}

	public ExecutionClaim claim(ExecutionInsert insert) {
		Optional<StoredExecution> inserted = bind(INSERT_SQL, insert)
				.query(this::mapRow)
				.optional();
		if (inserted.isPresent()) {
			return ExecutionClaim.claimed(inserted.get());
		}
		return classify(insert);
	}

	public StoredExecution complete(
			UUID executionId,
			ExecutionState state,
			ExecutionReason reason,
			String resultRef,
			String outcomeCode,
			UUID evidenceEventId) {
		int updated = jdbcClient.sql(COMPLETE_SQL)
				.param("executionId", executionId)
				.param("state", state.name())
				.param("reason", reason.name())
				.param("resultRef", resultRef, Types.VARCHAR)
				.param("outcomeCode", outcomeCode, Types.VARCHAR)
				.param("evidenceEventId", evidenceEventId, Types.OTHER)
				.update();
		if (updated != 1) {
			throw new IllegalStateException("Could not finish execution " + executionId);
		}
		return find(executionId).orElseThrow();
	}

	public List<StoredExecution> findByCallId(UUID callId) {
		return jdbcClient.sql("""
				SELECT execution_id, call_id, action_id, tool_name,
				       CAST(arguments AS text) AS arguments_text, customer_reference,
				       state, reason,
				       CAST(required_scopes AS text) AS required_scopes_text,
				       CAST(missing_scopes AS text) AS missing_scopes_text,
				       sequence_watermark, result_ref, outcome_code, evidence_event_id,
				       created_at, completed_at
				FROM tool_executions
				WHERE call_id = :callId
				ORDER BY created_at
				""")
				.param("callId", callId)
				.query(this::mapRow)
				.list();
	}

	public Optional<StoredExecution> find(UUID executionId) {
		return jdbcClient.sql(FIND_BY_ID_SQL)
				.param("executionId", executionId)
				.query(this::mapRow)
				.optional();
	}

	private ExecutionClaim classify(ExecutionInsert insert) {
		Optional<StoredExecution> existing = find(insert.executionId());
		if (existing.isPresent()) {
			StoredExecution stored = existing.get();
			if (sameAttempt(stored, insert)) {
				return ExecutionClaim.duplicate(stored);
			}
			throw new ExecutionConflictException(
					"Execution ID " + insert.executionId() + " is already associated with different content");
		}
		Optional<StoredExecution> action = jdbcClient.sql(FIND_ACTIVE_ACTION_SQL)
				.param("callId", insert.callId())
				.param("actionId", insert.actionId())
				.query(this::mapRow)
				.optional();
		if (action.isPresent()) {
			throw new ExecutionConflictException(
					"Action ID " + insert.actionId() + " is already used for call " + insert.callId());
		}
		return ExecutionClaim.retry();
	}

	private boolean sameAttempt(StoredExecution stored, ExecutionInsert insert) {
		return stored.sameAttempt(insert.callId(), insert.actionId(), insert.toolName())
				&& jsonMapper.readTree(stored.argumentsJson()).equals(jsonMapper.readTree(insert.argumentsJson()));
	}

	private JdbcClient.StatementSpec bind(String sql, ExecutionInsert insert) {
		return jdbcClient.sql(sql)
				.param("executionId", insert.executionId())
				.param("callId", insert.callId())
				.param("actionId", insert.actionId())
				.param("toolName", insert.toolName())
				.param("arguments", insert.argumentsJson())
				.param("customerReference", insert.customerReference(), Types.VARCHAR)
				.param("state", insert.state().name())
				.param("reason", insert.reason().name())
				.param("requiredScopes", insert.requiredScopesJson())
				.param("missingScopes", insert.missingScopesJson())
				.param("sequenceWatermark", insert.sequenceWatermark())
				.param("resultRef", insert.resultRef(), Types.VARCHAR)
				.param("outcomeCode", insert.outcomeCode(), Types.VARCHAR)
				.param("evidenceEventId", insert.evidenceEventId(), Types.OTHER)
				.param("completedAt", insert.completedAt(), Types.TIMESTAMP_WITH_TIMEZONE);
	}

	private StoredExecution mapRow(ResultSet resultSet, int row) throws SQLException {
		OffsetDateTime completedAt = resultSet.getObject("completed_at", OffsetDateTime.class);
		return new StoredExecution(
				resultSet.getObject("execution_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getObject("action_id", UUID.class),
				resultSet.getString("tool_name"),
				resultSet.getString("arguments_text"),
				resultSet.getString("customer_reference"),
				ExecutionState.valueOf(resultSet.getString("state")),
				ExecutionReason.valueOf(resultSet.getString("reason")),
				jsonMapper.readValue(resultSet.getString("required_scopes_text"), SCOPE_LIST),
				jsonMapper.readValue(resultSet.getString("missing_scopes_text"), SCOPE_LIST),
				resultSet.getLong("sequence_watermark"),
				resultSet.getString("result_ref"),
				resultSet.getString("outcome_code"),
				resultSet.getObject("evidence_event_id", UUID.class),
				resultSet.getObject("created_at", OffsetDateTime.class).toInstant(),
				completedAt == null ? null : completedAt.toInstant());
	}

}
