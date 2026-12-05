package com.vigilant.safety.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.vigilant.safety.SafetyDecision;
import com.vigilant.safety.SafetyDecision.Outcome;
import com.vigilant.safety.SafetyDecision.Reason;
import com.vigilant.safety.SafetyDecisionConflictException;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class SafetyDecisionRepository {

	private static final TypeReference<List<String>> SCOPE_LIST = new TypeReference<>() {
	};

	private static final String INSERT_SQL = """
			INSERT INTO safety_decisions (
			    decision_id,
			    call_id,
			    action_id,
			    tool_name,
			    outcome,
			    reason,
			    required_scopes,
			    missing_scopes,
			    sequence_watermark
			) VALUES (
			    :decisionId,
			    :callId,
			    :actionId,
			    :toolName,
			    :outcome,
			    :reason,
			    CAST(:requiredScopes AS jsonb),
			    CAST(:missingScopes AS jsonb),
			    :sequenceWatermark
			)
			ON CONFLICT DO NOTHING
			RETURNING decision_id, call_id, action_id, tool_name, outcome, reason,
			          CAST(required_scopes AS text) AS required_scopes_text,
			          CAST(missing_scopes AS text) AS missing_scopes_text,
			          sequence_watermark, decided_at
			""";

	private static final String FIND_SQL = """
			SELECT decision_id, call_id, action_id, tool_name, outcome, reason,
			       CAST(required_scopes AS text) AS required_scopes_text,
			       CAST(missing_scopes AS text) AS missing_scopes_text,
			       sequence_watermark, decided_at
			FROM safety_decisions
			WHERE decision_id = :decisionId
			""";

	private final JdbcClient jdbcClient;
	private final JsonMapper jsonMapper;

	public SafetyDecisionRepository(JdbcClient jdbcClient, JsonMapper jsonMapper) {
		this.jdbcClient = jdbcClient;
		this.jsonMapper = jsonMapper;
	}

	public DecisionWrite save(UUID decisionId, SafetyDecision decision) {
		Optional<StoredSafetyDecision> inserted = bindInsert(decisionId, decision)
				.query(this::mapRow)
				.optional();
		if (inserted.isPresent()) {
			return DecisionWrite.recorded(inserted.get());
		}
		return classify(decisionId, decision.callId(), decision.actionId(), decision.toolName());
	}

	public List<StoredSafetyDecision> findByCallId(UUID callId) {
		return jdbcClient.sql("""
				SELECT decision_id, call_id, action_id, tool_name, outcome, reason,
				       CAST(required_scopes AS text) AS required_scopes_text,
				       CAST(missing_scopes AS text) AS missing_scopes_text,
				       sequence_watermark, decided_at
				FROM safety_decisions
				WHERE call_id = :callId
				ORDER BY decided_at
				""")
				.param("callId", callId)
				.query(this::mapRow)
				.list();
	}

	public DecisionWrite classify(UUID decisionId, UUID callId, UUID actionId, String toolName) {
		Optional<StoredSafetyDecision> stored = jdbcClient.sql(FIND_SQL)
				.param("decisionId", decisionId)
				.query(this::mapRow)
				.optional();
		if (stored.isEmpty()) {
			return DecisionWrite.retry();
		}
		StoredSafetyDecision existing = stored.get();
		if (!existing.sameAttempt(callId, actionId, toolName)) {
			throw new SafetyDecisionConflictException(
					"Decision ID " + decisionId + " is already associated with different content");
		}
		return DecisionWrite.duplicate(existing);
	}

	private JdbcClient.StatementSpec bindInsert(UUID decisionId, SafetyDecision decision) {
		return jdbcClient.sql(INSERT_SQL)
				.param("decisionId", decisionId)
				.param("callId", decision.callId())
				.param("actionId", decision.actionId())
				.param("toolName", decision.toolName())
				.param("outcome", decision.outcome().name())
				.param("reason", decision.reason().name())
				.param("requiredScopes", scopesJson(decision.requiredScopes()))
				.param("missingScopes", scopesJson(decision.missingScopes()))
				.param("sequenceWatermark", decision.sequenceWatermark());
	}

	private String scopesJson(Set<String> scopes) {
		List<String> sorted = scopes.stream().sorted().toList();
		return jsonMapper.writeValueAsString(sorted);
	}

	private StoredSafetyDecision mapRow(ResultSet resultSet, int row) throws SQLException {
		return new StoredSafetyDecision(
				resultSet.getObject("decision_id", UUID.class),
				resultSet.getObject("call_id", UUID.class),
				resultSet.getObject("action_id", UUID.class),
				resultSet.getString("tool_name"),
				Outcome.valueOf(resultSet.getString("outcome")),
				Reason.valueOf(resultSet.getString("reason")),
				jsonMapper.readValue(resultSet.getString("required_scopes_text"), SCOPE_LIST),
				jsonMapper.readValue(resultSet.getString("missing_scopes_text"), SCOPE_LIST),
				resultSet.getLong("sequence_watermark"),
				resultSet.getObject("decided_at", OffsetDateTime.class).toInstant());
	}

}
