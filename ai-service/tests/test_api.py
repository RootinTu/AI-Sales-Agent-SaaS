from collections.abc import AsyncIterator
import logging

from fastapi.testclient import TestClient

from app.main import app
from app.core.config import settings
from app.features.agent.schemas import AgentDecision, AgentPlanResponse
from app.features.chat.schemas import StreamEvent
from app.llm.schemas import ModelResponse, ModelUsage


def configuration() -> dict[str, str]:
    return {"api_key": "test-key", "base_url": "https://example.invalid/v1", "model": "test-model"}


def test_health() -> None:
    response = TestClient(app).get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "ok"}


def test_connection_endpoint(monkeypatch) -> None:
    async def fake_test(_request) -> ModelResponse:
        return ModelResponse(content="连接成功", model="test-model")

    monkeypatch.setattr("app.features.model.service.test_connection", fake_test)
    response = TestClient(app).post("/v1/model/test", json=configuration())
    assert response.status_code == 200
    assert response.json()["content"] == "连接成功"


def test_stream_endpoint_emits_ndjson(monkeypatch) -> None:
    async def fake_stream(_request) -> AsyncIterator[StreamEvent]:
        yield StreamEvent(type="delta", text="你好", model="test-model")
        yield StreamEvent(type="usage", usage=ModelUsage(input_tokens=4, output_tokens=2, total_tokens=6))

    monkeypatch.setattr("app.features.chat.service.stream_assistant_reply", fake_stream)
    payload = configuration() | {"user_request": "测试", "verified_result": "成功"}
    response = TestClient(app).post("/v1/chat/stream", json=payload)
    assert response.status_code == 200
    lines = response.text.strip().splitlines()
    assert '"text": "你好"' in lines[0]
    assert '"total_tokens": 6' in lines[1]


def test_internal_token_is_required_when_configured(monkeypatch) -> None:
    monkeypatch.setattr(settings, "token", "internal-token")
    response = TestClient(app).post("/v1/model/test", json=configuration())
    assert response.status_code == 401


def test_agent_plan_endpoint(monkeypatch) -> None:
    async def fake_plan(_request) -> AgentPlanResponse:
        return AgentPlanResponse(decision=AgentDecision(intent="ANSWER", response="可以"))

    monkeypatch.setattr("app.features.agent.workflow.create_agent_plan", fake_plan)
    payload = configuration() | {"user_message": "你好", "available_tools": []}
    response = TestClient(app).post("/v1/agent/plan", json=payload)
    assert response.status_code == 200
    assert response.json()["decision"]["intent"] == "ANSWER"


def test_agent_plan_accepts_legacy_camel_case_payload(monkeypatch) -> None:
    async def fake_plan(request) -> AgentPlanResponse:
        assert request.api_key == "test-key"
        assert request.user_message == "新增客户"
        assert request.available_tools[0].risk_level == "HIGH"
        assert request.available_tools[0].required_fields == ["name"]
        return AgentPlanResponse(decision=AgentDecision(intent="ANSWER", response="可以"))

    monkeypatch.setattr("app.features.agent.workflow.create_agent_plan", fake_plan)
    payload = {
        "apiKey": "test-key",
        "baseUrl": "https://example.invalid/v1",
        "model": "test-model",
        "userMessage": "新增客户",
        "businessContext": {},
        "availableTools": [{
            "name": "customer.create",
            "riskLevel": "HIGH",
            "requiredFields": ["name"],
        }],
    }

    response = TestClient(app).post("/v1/agent/plan", json=payload)

    assert response.status_code == 200


def test_validation_error_logs_fields_without_request_values(caplog) -> None:
    with caplog.at_level(logging.WARNING, logger="app.main"):
        response = TestClient(app).post("/v1/agent/plan", json={"api_key": "do-not-log"})

    assert response.status_code == 422
    assert "body.base_url" in caplog.text
    assert "body.model" in caplog.text
    assert "body.user_message" in caplog.text
    assert "do-not-log" not in caplog.text


def test_knowledge_query_without_candidates_does_not_call_model() -> None:
    payload = configuration() | {"query": "报价怎么审批", "candidates": []}
    response = TestClient(app).post("/v1/knowledge/query", json=payload)
    assert response.status_code == 200
    assert response.json()["sources"] == []
    assert "没有找到" in response.json()["content"]


def test_stream_endpoint_accepts_agent_mode_and_history(monkeypatch) -> None:
    captured = {}

    async def fake_stream(request) -> AsyncIterator[StreamEvent]:
        captured["mode"] = request.mode
        captured["history"] = request.conversation_history
        yield StreamEvent(type="delta", text="自主模式回复", model="test-model")

    monkeypatch.setattr("app.features.chat.service.stream_assistant_reply", fake_stream)
    payload = configuration() | {
        "user_request": "跟进他",
        "verified_result": "已查到云岚科技",
        "mode": "AGENT",
        "conversation_history": [{"role": "user", "content": "先看云岚科技"}],
    }
    response = TestClient(app).post("/v1/chat/stream", json=payload)
    assert response.status_code == 200
    assert captured["mode"] == "AGENT"
    assert len(captured["history"]) == 1
    assert '"text": "自主模式回复"' in response.text


def test_stream_endpoint_accepts_draft_mode_and_uses_draft_prompt(monkeypatch) -> None:
    captured_messages = []

    class FakeChunk:
        def __init__(self, content: str) -> None:
            self.id = "chunk-1"
            self.content = content
            self.usage_metadata = None
            self.response_metadata = {"model_name": "test-model"}

    class FakeModel:
        async def astream(self, messages):
            captured_messages.extend(messages)
            yield FakeChunk("您好，感谢咨询，目前常规交期约 7 个工作日。")

    monkeypatch.setattr("app.features.chat.service.create_chat_model", lambda *_args, **_kwargs: FakeModel())
    payload = configuration() | {
        "user_request": "请回复客户的交期询问",
        "verified_result": "渠道：飞书单聊\nCRM 状态：尚未建档",
        "mode": "DRAFT",
    }
    response = TestClient(app).post("/v1/chat/stream", json=payload)
    assert response.status_code == 200
    assert '"text": "您好，感谢咨询，目前常规交期约 7 个工作日。"' in response.text
    assert len(captured_messages) == 2
    assert "严禁输出任何模板化汇报" in captured_messages[0].content
    assert "销售工作台的助手" not in captured_messages[0].content
    assert "已核实的业务结果：" not in captured_messages[1].content
