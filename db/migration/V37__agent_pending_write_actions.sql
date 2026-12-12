-- V37: 自主 Agent 写入操作人工审核待确认表（默认仅自动读，所有写操作需用户弹窗批准后才执行）

CREATE TABLE IF NOT EXISTS agent_pending_write_action (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization(id),
    member_id uuid NOT NULL,
    user_id uuid NOT NULL,
    conversation_id uuid,
    tool_name varchar(80) NOT NULL,
    title varchar(200) NOT NULL,
    summary varchar(1000) NOT NULL,
    risk_level varchar(16) NOT NULL DEFAULT 'MEDIUM',
    arguments_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    preview_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    status varchar(24) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'FAILED')),
    result_summary varchar(1000),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    decided_at timestamptz,
    expires_at timestamptz NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_agent_pending_write_org_user_status
    ON agent_pending_write_action (organization_id, user_id, status, created_at DESC);
