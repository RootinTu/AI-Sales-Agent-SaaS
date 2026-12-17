import asyncio

from langchain_core.messages import AIMessage

from app.features.agent.schemas import (
    AgentDecision,
    AgentPlanRequest,
    ConversationTurn,
    ToolDefinition,
    ToolObservation,
)
from app.features.agent.workflow import create_agent_plan, validate
from app.features.knowledge.schemas import KnowledgeCandidate
from app.features.knowledge.workflow import rank_candidates


def model_configuration() -> dict[str, str]:
    return {"api_key": "test", "base_url": "https://example.invalid/v1", "model": "test-model"}


def test_high_risk_plan_requires_java_approval() -> None:
    request = AgentPlanRequest(
        **model_configuration(),
        user_message="给客户发送邮件",
        available_tools=[ToolDefinition(
            name="email.send",
            description="发送邮件",
            risk_level="HIGH",
            required_fields=["customerId"],
        )],
    )
    result = asyncio.run(validate({
        "request": request,
        "decision": AgentDecision(
            intent="BUSINESS_ACTION",
            tool_name="email.send",
            arguments={"customerId": "customer-1"},
            confidence=0.9,
        ),
    }))
    assert result["requires_approval"] is True
    assert result["validation_errors"] == []


def test_unavailable_tool_is_rejected() -> None:
    request = AgentPlanRequest(**model_configuration(), user_message="删除全部客户")
    result = asyncio.run(validate({
        "request": request,
        "decision": AgentDecision(
            intent="BUSINESS_ACTION",
            tool_name="customer.delete_all",
            confidence=0.8,
        ),
    }))
    assert result["decision"].intent == "CLARIFY"
    assert result["decision"].tool_name is None
    assert result["validation_errors"] == ["计划引用了未授权工具"]


def test_langgraph_planner_returns_validated_plan(monkeypatch) -> None:
    class FakeStructuredModel:
        async def ainvoke(self, _messages):
            return {
                "raw": AIMessage(content="", usage_metadata={
                    "input_tokens": 10,
                    "output_tokens": 5,
                    "total_tokens": 15,
                }),
                "parsed": AgentDecision(
                    intent="BUSINESS_ACTION",
                    tool_name="customer.create",
                    arguments={"name": "云岚科技"},
                    confidence=0.95,
                ),
                "parsing_error": None,
            }

    class FakeModel:
        def with_structured_output(self, *_args, **_kwargs):
            return FakeStructuredModel()

    monkeypatch.setattr("app.features.agent.workflow.create_chat_model", lambda _request: FakeModel())
    request = AgentPlanRequest(
        **model_configuration(),
        user_message="新增客户云岚科技",
        available_tools=[ToolDefinition(
            name="customer.create",
            description="新增客户",
            required_fields=["name"],
        )],
    )
    response = asyncio.run(create_agent_plan(request))
    assert response.decision.tool_name == "customer.create"
    assert response.validation_errors == []
    assert response.usage.total_tokens == 15


def test_planner_falls_back_when_structured_output_is_unsupported(monkeypatch) -> None:
    class UnsupportedStructuredModel:
        async def ainvoke(self, _messages):
            raise RuntimeError("response_format is not supported")

    class FakeModel:
        def with_structured_output(self, *_args, **_kwargs):
            return UnsupportedStructuredModel()

        async def ainvoke(self, _messages):
            return AIMessage(
                content=(
                    "```json\n"
                    '{"intent":"BUSINESS_ACTION","response":"",'
                    '"tool_name":"customer.create",'
                    '"arguments":{"name":"云岚科技"},"confidence":0.91}'
                    "\n```"
                ),
                usage_metadata={
                    "input_tokens": 20,
                    "output_tokens": 10,
                    "total_tokens": 30,
                },
            )

    monkeypatch.setattr("app.features.agent.workflow.create_chat_model", lambda _request: FakeModel())
    request = AgentPlanRequest(
        **model_configuration(),
        user_message="新增客户云岚科技",
        available_tools=[ToolDefinition(
            name="customer.create",
            description="新增客户",
            required_fields=["name"],
        )],
    )

    response = asyncio.run(create_agent_plan(request))

    assert response.decision.tool_name == "customer.create"
    assert response.validation_errors == []
    assert response.usage.total_tokens == 30


def test_planner_returns_clarify_when_fallback_json_is_invalid(monkeypatch) -> None:
    class EmptyStructuredModel:
        async def ainvoke(self, _messages):
            return {"raw": AIMessage(content=""), "parsed": None, "parsing_error": "invalid"}

    class FakeModel:
        def with_structured_output(self, *_args, **_kwargs):
            return EmptyStructuredModel()

        async def ainvoke(self, _messages):
            return AIMessage(content="暂时无法判断用户意图")

    monkeypatch.setattr("app.features.agent.workflow.create_chat_model", lambda _request: FakeModel())
    request = AgentPlanRequest(**model_configuration(), user_message="帮我处理一下")

    response = asyncio.run(create_agent_plan(request))

    assert response.decision.intent == "CLARIFY"
    assert response.decision.tool_name is None
    assert response.validation_errors == []


def test_knowledge_candidates_are_ranked_and_limited() -> None:
    candidates = [
        KnowledgeCandidate(id="pricing", title="报价流程", content="报价单需要销售经理审批后才能发送给客户。"),
        KnowledgeCandidate(id="leave", title="请假制度", content="员工请假需要在人事系统提交申请。"),
        KnowledgeCandidate(id="email", title="报价邮件", content="发送报价邮件前需要核对客户邮箱和报价附件。"),
    ]
    sources = rank_candidates("报价发送前需要什么审批", candidates, top_k=2)
    assert {source.id for source in sources} == {"pricing", "email"}
    assert len(sources) == 2
    assert sources[0].score >= sources[1].score


def test_agent_mode_includes_history_and_observations_and_prevents_duplicate_calls(monkeypatch) -> None:
    captured_messages = []

    class FakeStructuredModel:
        async def ainvoke(self, messages):
            captured_messages.extend(messages)
            return {
                "raw": AIMessage(content="", usage_metadata={"input_tokens": 12, "output_tokens": 8, "total_tokens": 20}),
                "parsed": AgentDecision(
                    intent="BUSINESS_ACTION",
                    thought="再次查一下客户详情",
                    tool_name="customer.detail",
                    arguments={"customerName": "云岚科技"},
                    confidence=0.9,
                ),
                "parsing_error": None,
            }

    class FakeModel:
        def with_structured_output(self, *_args, **_kwargs):
            return FakeStructuredModel()

    monkeypatch.setattr("app.features.agent.workflow.create_chat_model", lambda _request: FakeModel())
    request = AgentPlanRequest(
        **model_configuration(),
        user_message="继续分析云岚科技",
        mode="AGENT",
        conversation_history=[ConversationTurn(role="user", content="我昨天聊过云岚科技")],
        observations=[ToolObservation(
            step=1,
            tool_name="customer.detail",
            arguments={"customerName": "云岚科技"},
            status="SUCCEEDED",
            summary="已查询客户",
            output={"name": "云岚科技"},
        )],
        available_tools=[ToolDefinition(name="customer.detail", description="查询客户详情", required_fields=["customerName"])],
    )
    response = asyncio.run(create_agent_plan(request))
    assert "我昨天聊过云岚科技" in captured_messages[1].content
    assert "步骤 1: 工具=customer.detail" in captured_messages[1].content
    assert response.decision.intent == "ANSWER"
    assert response.decision.tool_name is None


def test_agent_mode_routes_knowledge_query_to_tool_when_available() -> None:
    request = AgentPlanRequest(
        **model_configuration(),
        user_message="私有化折扣审批流程是什么",
        mode="AGENT",
        available_tools=[ToolDefinition(name="knowledge.query", description="查知识库", required_fields=["question"])],
    )
    result = asyncio.run(validate({
        "request": request,
        "decision": AgentDecision(
            intent="KNOWLEDGE_QUERY",
            thought="需要先查企业知识库",
            confidence=0.9,
        ),
    }))
    assert result["decision"].intent == "BUSINESS_ACTION"
    assert result["decision"].tool_name == "knowledge.query"
    assert result["decision"].arguments == {"question": "私有化折扣审批流程是什么"}


def test_desktop_observations_use_sliding_window_compression_and_allow_up_to_30_steps(monkeypatch) -> None:
    captured_messages = []

    class FakeStructuredModel:
        async def ainvoke(self, messages):
            captured_messages.extend(messages)
            return {
                "raw": AIMessage(content="", usage_metadata={"input_tokens": 10, "output_tokens": 5, "total_tokens": 15}),
                "parsed": AgentDecision(intent="ANSWER", response="已完成桌面操作", confidence=0.95),
                "parsing_error": None,
            }

    class FakeModel:
        def with_structured_output(self, *_args, **_kwargs):
            return FakeStructuredModel()

    monkeypatch.setattr("app.features.agent.workflow.create_chat_model", lambda _request: FakeModel())
    observations = []
    for step in range(1, 13):
        if step in (1, 12):
            observations.append(ToolObservation(
                step=step,
                tool_name="desktop.get_app_state",
                arguments={"app": "EXCEL"},
                status="SUCCEEDED",
                summary=f"状态{step}",
                output={"axState": ("CELL_" + str(step) + "_") * 320},
            ))
        else:
            observations.append(ToolObservation(
                step=step,
                tool_name="desktop.set_value",
                arguments={"app": "EXCEL", "element_index": str(step), "value": f"V{step}"},
                status="SUCCEEDED",
                summary=f"写入{step}",
                output={"ok": True},
            ))

    request = AgentPlanRequest(
        **model_configuration(),
        user_message="批量读取并填写 Excel",
        mode="AGENT",
        observations=observations,
        available_tools=[ToolDefinition(
            name="desktop.get_app_state",
            description="读取界面",
            required_fields=["app"],
            execution_target="CLIENT",
        )],
    )
    response = asyncio.run(create_agent_plan(request))
    assert response.decision.intent == "ANSWER"
    prompt_text = captured_messages[1].content
    assert "[端侧本机] desktop.get_app_state" in prompt_text
    assert "...(历史界面/文档已压缩)" in prompt_text
    assert "CELL_12_" * 100 in prompt_text


def test_desktop_refresh_get_app_state_is_not_blocked_until_repeated_consecutively() -> None:
    tools = [ToolDefinition(name="desktop.get_app_state", description="读取界面", required_fields=["app"], execution_target="CLIENT")]
    single_obs_req = AgentPlanRequest(
        **model_configuration(),
        user_message="继续操作 Excel",
        mode="AGENT",
        observations=[ToolObservation(
            step=1,
            tool_name="desktop.get_app_state",
            arguments={"app": "EXCEL"},
            status="SUCCEEDED",
            summary="第1次读取",
            output={"axState": "ok"},
        )],
        available_tools=tools,
    )
    res1 = asyncio.run(validate({
        "request": single_obs_req,
        "decision": AgentDecision(intent="BUSINESS_ACTION", tool_name="desktop.get_app_state", arguments={"app": "EXCEL"}, confidence=0.9),
    }))
    assert res1["decision"].intent == "BUSINESS_ACTION"
    assert res1["decision"].tool_name == "desktop.get_app_state"

    two_obs_req = single_obs_req.model_copy(update={
        "observations": [
            single_obs_req.observations[0],
            ToolObservation(step=2, tool_name="desktop.get_app_state", arguments={"app": "EXCEL"}, status="SUCCEEDED", summary="第2次读取", output={"axState": "ok"}),
        ],
    })
    res2 = asyncio.run(validate({
        "request": two_obs_req,
        "decision": AgentDecision(intent="BUSINESS_ACTION", tool_name="desktop.get_app_state", arguments={"app": "EXCEL"}, confidence=0.9),
    }))
    assert res2["decision"].intent == "ANSWER"


def test_desktop_docx_tool_marked_high_risk_requires_approval() -> None:
    request = AgentPlanRequest(
        **model_configuration(),
        user_message="填充报价单模板",
        mode="AGENT",
        available_tools=[ToolDefinition(
            name="desktop.docx_fill_template",
            description="填充 Word 模板",
            risk_level="HIGH",
            required_fields=["sourcePath", "replacements"],
            execution_target="CLIENT",
        )],
    )
    result = asyncio.run(validate({
        "request": request,
        "decision": AgentDecision(
            intent="BUSINESS_ACTION",
            tool_name="desktop.docx_fill_template",
            arguments={"sourcePath": "C:\\Docs\\模板.docx", "replacements": {"{{client}}": "和成科技"}},
            confidence=0.92,
        ),
    }))
    assert result["requires_approval"] is True
    assert result["validation_errors"] == []
