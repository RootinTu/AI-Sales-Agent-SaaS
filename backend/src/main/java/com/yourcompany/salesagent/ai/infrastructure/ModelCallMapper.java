package com.yourcompany.salesagent.ai.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface ModelCallMapper {

	@Select("""
			SELECT COALESCE(SUM(input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(completed_at) AS last_called_at
			FROM model_call
			WHERE organization_id = #{organizationId}
			  AND provider = #{provider}
			  AND status = 'SUCCEEDED'
			""")
	ModelUsageSummaryRow selectUsageSummary(
			@Param("organizationId") UUID organizationId,
			@Param("provider") String provider);

	@Select("""
			SELECT COALESCE(SUM(input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(completed_at) AS last_called_at
			FROM model_call
			WHERE organization_id = #{organizationId}
			  AND status = 'SUCCEEDED'
			""")
	ModelUsageSummaryRow selectAllUsageSummary(@Param("organizationId") UUID organizationId);

	@Select("""
			SELECT COALESCE(SUM(input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(completed_at) AS last_called_at
			FROM model_call
			WHERE organization_id = #{organizationId}
			  AND status = 'SUCCEEDED'
			  AND purpose = 'KNOWLEDGE_EMBEDDING'
			""")
	ModelUsageSummaryRow selectEmbeddingUsageSummary(@Param("organizationId") UUID organizationId);

	@Select("""
			SELECT COALESCE(SUM(input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(completed_at) AS last_called_at
			FROM model_call
			WHERE organization_id = #{organizationId}
			  AND status = 'SUCCEEDED'
			  AND (
			      purpose = 'AGENT_PLAN'
			      OR COALESCE(input_snapshot->>'mode', '') = 'AGENT'
			      OR provider = 'VOLCENGINE_ARK'
			  )
			""")
	ModelUsageSummaryRow selectAgentUsageSummary(@Param("organizationId") UUID organizationId);

	@Select("""
			SELECT provider,
			       model,
			       COALESCE(SUM(input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(completed_at) AS last_called_at
			FROM model_call
			WHERE organization_id = #{organizationId}
			  AND status = 'SUCCEEDED'
			  AND (
			      purpose = 'AGENT_PLAN'
			      OR COALESCE(input_snapshot->>'mode', '') = 'AGENT'
			      OR provider = 'VOLCENGINE_ARK'
			  )
			GROUP BY provider, model
			ORDER BY (COALESCE(SUM(input_tokens), 0) + COALESCE(SUM(output_tokens), 0)) DESC, model ASC
			""")
	List<ModelUsageBreakdownRow> selectAgentUsageByModel(@Param("organizationId") UUID organizationId);

	@Select("""
			SELECT provider,
			       model,
			       COALESCE(SUM(input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(completed_at) AS last_called_at
			FROM model_call
			WHERE organization_id = #{organizationId}
			  AND status = 'SUCCEEDED'
			  AND (
			      purpose = 'AGENT_PLAN'
			      OR COALESCE(input_snapshot->>'mode', '') = 'AGENT'
			      OR provider = 'VOLCENGINE_ARK'
			  )
			  AND COALESCE(completed_at, started_at) >= #{since}
			GROUP BY provider, model
			""")
	List<ModelUsageBreakdownRow> selectAgentUsageByModelSince(
			@Param("organizationId") UUID organizationId,
			@Param("since") Instant since);

	@Select("""
			SELECT COALESCE(SUM(mc.input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(mc.output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(mc.cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(mc.completed_at) AS last_called_at
			FROM model_call mc
			JOIN organization_member m
			  ON m.organization_id = mc.organization_id AND m.id = mc.member_id
			JOIN organization_member cur
			  ON cur.user_id = m.user_id
			WHERE cur.organization_id = #{organizationId}
			  AND cur.id = #{memberId}
			  AND mc.status = 'SUCCEEDED'
			  AND (
			      mc.purpose = 'AGENT_PLAN'
			      OR COALESCE(mc.input_snapshot->>'mode', '') = 'AGENT'
			      OR mc.provider = 'VOLCENGINE_ARK'
			  )
			""")
	ModelUsageSummaryRow selectUserAgentUsageSummary(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	@Select("""
			SELECT mc.provider,
			       mc.model,
			       COALESCE(SUM(mc.input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(mc.output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(mc.cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(mc.completed_at) AS last_called_at
			FROM model_call mc
			JOIN organization_member m
			  ON m.organization_id = mc.organization_id AND m.id = mc.member_id
			JOIN organization_member cur
			  ON cur.user_id = m.user_id
			WHERE cur.organization_id = #{organizationId}
			  AND cur.id = #{memberId}
			  AND mc.status = 'SUCCEEDED'
			  AND (
			      mc.purpose = 'AGENT_PLAN'
			      OR COALESCE(mc.input_snapshot->>'mode', '') = 'AGENT'
			      OR mc.provider = 'VOLCENGINE_ARK'
			  )
			GROUP BY mc.provider, mc.model
			ORDER BY (COALESCE(SUM(mc.input_tokens), 0) + COALESCE(SUM(mc.output_tokens), 0)) DESC, mc.model ASC
			""")
	List<ModelUsageBreakdownRow> selectUserAgentUsageByModel(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	@Select("""
			SELECT mc.provider,
			       mc.model,
			       COALESCE(SUM(mc.input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(mc.output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(mc.cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(mc.completed_at) AS last_called_at
			FROM model_call mc
			JOIN organization_member m
			  ON m.organization_id = mc.organization_id AND m.id = mc.member_id
			JOIN organization_member cur
			  ON cur.user_id = m.user_id
			WHERE cur.organization_id = #{organizationId}
			  AND cur.id = #{memberId}
			  AND mc.status = 'SUCCEEDED'
			  AND (
			      mc.purpose = 'AGENT_PLAN'
			      OR COALESCE(mc.input_snapshot->>'mode', '') = 'AGENT'
			      OR mc.provider = 'VOLCENGINE_ARK'
			  )
			  AND COALESCE(mc.completed_at, mc.started_at) >= #{since}
			GROUP BY mc.provider, mc.model
			""")
	List<ModelUsageBreakdownRow> selectUserAgentUsageByModelSince(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("since") Instant since);

	@Select("""
			SELECT provider,
			       model,
			       COALESCE(SUM(input_tokens), 0)::bigint AS input_tokens,
			       COALESCE(SUM(output_tokens), 0)::bigint AS output_tokens,
			       COALESCE(SUM(cached_input_tokens), 0)::bigint AS cached_input_tokens,
			       COUNT(*)::bigint AS successful_calls,
			       MAX(completed_at) AS last_called_at
			FROM model_call
			WHERE organization_id = #{organizationId}
			  AND status = 'SUCCEEDED'
			GROUP BY provider, model
			ORDER BY (COALESCE(SUM(input_tokens), 0) + COALESCE(SUM(output_tokens), 0)) DESC, model ASC
			""")
	List<ModelUsageBreakdownRow> selectUsageByModel(@Param("organizationId") UUID organizationId);

	@Select("""
			SELECT quota.allocated_tokens,
			       COALESCE(SUM(CASE WHEN model_usage.status = 'SUCCEEDED'
			                              AND model_usage.purpose <> 'KNOWLEDGE_EMBEDDING'
			                              AND COALESCE(model_usage.input_snapshot->>'independentAgentChannel', 'false') <> 'true'
			                              AND NOT (model_usage.purpose = 'AGENT_PLAN' AND model_usage.provider <> 'QWEN')
			                         THEN COALESCE(model_usage.input_tokens, 0) + COALESCE(model_usage.output_tokens, 0)
			                         ELSE 0 END), 0)::bigint AS used_tokens,
			       quota.embedding_allocated_tokens,
			       COALESCE(SUM(CASE WHEN model_usage.status = 'SUCCEEDED'
			                              AND model_usage.purpose = 'KNOWLEDGE_EMBEDDING'
			                              AND model_usage.provider <> 'VOLCENGINE_ARK'
			                         THEN COALESCE(model_usage.input_tokens, 0) + COALESCE(model_usage.output_tokens, 0)
			                         ELSE 0 END), 0)::bigint AS embedding_used_tokens,
			       budget.embedding_total_tokens AS team_embedding_budget_tokens
			FROM organization_member member
			LEFT JOIN member_token_quota quota
			       ON quota.organization_id = member.organization_id AND quota.member_id = member.id
			LEFT JOIN organization_token_budget budget
			       ON budget.organization_id = member.organization_id
			LEFT JOIN model_call model_usage
			       ON model_usage.organization_id = member.organization_id AND model_usage.member_id = member.id
			WHERE member.organization_id = #{organizationId} AND member.id = #{memberId}
			GROUP BY quota.allocated_tokens, quota.embedding_allocated_tokens, budget.embedding_total_tokens
			""")
	MemberTokenUsageRow selectMemberTokenUsage(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	@Insert("""
			INSERT INTO model_call (
			    id, organization_id, member_id, run_id, step_id, customer_id, purpose, provider, model,
			    provider_request_id, prompt_version, schema_version, status, attempt_no,
			    input_tokens, output_tokens, cached_input_tokens, latency_ms,
			    input_hash, output_hash, input_snapshot, output_snapshot,
			    error_code, error_message, started_at, completed_at
			) VALUES (
			    #{id}, #{organizationId}, #{memberId}, #{runId}, #{stepId}, #{customerId}, #{purpose}, #{provider}, #{model},
			    #{providerRequestId}, #{promptVersion}, #{schemaVersion}, #{status}, #{attemptNo},
			    #{inputTokens}, #{outputTokens}, #{cachedInputTokens}, #{latencyMs},
			    #{inputHash}, #{outputHash}, #{inputSnapshot,typeHandler=com.yourcompany.salesagent.shared.persistence.JsonbMapTypeHandler},
			    #{outputSnapshot,typeHandler=com.yourcompany.salesagent.shared.persistence.JsonbMapTypeHandler},
			    #{errorCode}, #{errorMessage}, #{startedAt}, #{completedAt}
			)
			""")
	void insertModelCall(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("runId") UUID runId,
			@Param("stepId") UUID stepId,
			@Param("customerId") UUID customerId,
			@Param("purpose") String purpose,
			@Param("provider") String provider,
			@Param("model") String model,
			@Param("providerRequestId") String providerRequestId,
			@Param("promptVersion") String promptVersion,
			@Param("schemaVersion") String schemaVersion,
			@Param("status") String status,
			@Param("attemptNo") int attemptNo,
			@Param("inputTokens") Long inputTokens,
			@Param("outputTokens") Long outputTokens,
			@Param("cachedInputTokens") Long cachedInputTokens,
			@Param("latencyMs") Long latencyMs,
			@Param("inputHash") String inputHash,
			@Param("outputHash") String outputHash,
			@Param("inputSnapshot") Map<String, Object> inputSnapshot,
			@Param("outputSnapshot") Map<String, Object> outputSnapshot,
			@Param("errorCode") String errorCode,
			@Param("errorMessage") String errorMessage,
			@Param("startedAt") Instant startedAt,
			@Param("completedAt") Instant completedAt);

	@Insert("""
			INSERT INTO usage_ledger (
			    id, organization_id, run_id, model_call_id, usage_type, provider, resource_name,
			    quantity, unit, unit_cost, total_cost, currency, pricing_version, occurred_at, metadata
			) VALUES (
			    #{id}, #{organizationId}, #{runId}, #{modelCallId}, #{usageType}, #{provider}, #{resourceName},
			    #{quantity}, #{unit}, #{unitCost}, #{totalCost}, #{currency}, #{pricingVersion}, #{occurredAt},
			    #{metadata,typeHandler=com.yourcompany.salesagent.shared.persistence.JsonbMapTypeHandler}
			)
			""")
	void insertUsageLedger(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("runId") UUID runId,
			@Param("modelCallId") UUID modelCallId,
			@Param("usageType") String usageType,
			@Param("provider") String provider,
			@Param("resourceName") String resourceName,
			@Param("quantity") BigDecimal quantity,
			@Param("unit") String unit,
			@Param("unitCost") BigDecimal unitCost,
			@Param("totalCost") BigDecimal totalCost,
			@Param("currency") String currency,
			@Param("pricingVersion") String pricingVersion,
			@Param("occurredAt") Instant occurredAt,
			@Param("metadata") Map<String, Object> metadata);
}
