-- V38: 自主 Agent 桌面端侧工具执行断点快照表（支持无状态 Pause & Resume 短连接接力）

CREATE TABLE IF NOT EXISTS agent_desktop_run (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization(id),
    member_id uuid NOT NULL,
    user_id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    storage_mode varchar(16) NOT NULL DEFAULT 'CLOUD',
    requested_model varchar(120),
    user_message text NOT NULL,
    snapshot_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    pending_call_id uuid,
    pending_tool_name varchar(80),
    status varchar(24) NOT NULL DEFAULT 'WAITING_CLIENT'
        CHECK (status IN ('WAITING_CLIENT', 'RUNNING', 'COMPLETED', 'ABORTED', 'EXPIRED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_agent_desktop_run_org_member_status
    ON agent_desktop_run (organization_id, member_id, status, expires_at);
