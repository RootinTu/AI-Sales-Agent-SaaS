-- V30: 除发件邮箱(SMTP)保留团队共享外，将 AI 模型、IMAP 收信箱、Telegram Bot、飞书机器人改为团队内个人(organization_id, member_id)独立配置。

-- 1. 个人专属 AI 模型与 Agent 通道配置表（保留原 ai_model_configuration 作为团队默认兜底配置）
CREATE TABLE IF NOT EXISTS member_ai_model_configuration (
    member_id                    uuid PRIMARY KEY,
    organization_id              uuid NOT NULL REFERENCES organization(id),
    provider                     varchar(40) NOT NULL DEFAULT 'QWEN',
    model_name                   varchar(120) NOT NULL,
    embedding_model              varchar(120),
    base_url                     varchar(500) NOT NULL,
    encrypted_api_key            text NOT NULL,
    agent_provider               varchar(40),
    agent_model_name             varchar(120),
    agent_base_url               varchar(500),
    encrypted_agent_api_key      text,
    agent_available_models       text,
    encrypted_agent_access_key   text,
    encrypted_agent_secret_key   text,
    agent_models_synced_at       timestamptz,
    agent_afp_baseline_5h        numeric(12, 3),
    agent_afp_baseline_7d        numeric(12, 3),
    agent_afp_baseline_30d       numeric(12, 3),
    agent_afp_calibrated_at      timestamptz,
    encryption_version           smallint NOT NULL DEFAULT 1,
    created_at                   timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at                   timestamptz NOT NULL DEFAULT clock_timestamp(),
    version                      bigint NOT NULL DEFAULT 0,
    FOREIGN KEY (organization_id, member_id) REFERENCES organization_member(organization_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_member_ai_model_provider CHECK (provider IN ('QWEN', 'VOLCENGINE_ARK', 'OPENAI_COMPATIBLE')),
    CONSTRAINT ck_member_ai_model_agent_provider CHECK (agent_provider IS NULL OR agent_provider IN ('QWEN', 'VOLCENGINE_ARK', 'OPENAI_COMPATIBLE')),
    CONSTRAINT ck_member_ai_model_encryption_version CHECK (encryption_version > 0),
    CONSTRAINT ck_member_ai_model_name_not_blank CHECK (btrim(model_name) <> ''),
    CONSTRAINT ck_member_ai_model_base_url_not_blank CHECK (btrim(base_url) <> ''),
    CONSTRAINT ck_member_ai_model_key_not_blank CHECK (btrim(encrypted_api_key) <> ''),
    CONSTRAINT ck_member_ai_afp_5h CHECK (agent_afp_baseline_5h IS NULL OR agent_afp_baseline_5h >= 0),
    CONSTRAINT ck_member_ai_afp_7d CHECK (agent_afp_baseline_7d IS NULL OR agent_afp_baseline_7d >= 0),
    CONSTRAINT ck_member_ai_afp_30d CHECK (agent_afp_baseline_30d IS NULL OR agent_afp_baseline_30d >= 0)
);

CREATE INDEX IF NOT EXISTS ix_member_ai_model_org
    ON member_ai_model_configuration (organization_id, member_id);

COMMENT ON TABLE member_ai_model_configuration IS '成员个人专属 AI 模型与 Agent 独立通道配置；未配置时自动回退团队 ai_model_configuration。';

-- 2. 邮件回复接收（IMAP）改为团队内个人配置 (organization_id, member_id)
ALTER TABLE mail_account ADD COLUMN IF NOT EXISTS member_id uuid;

UPDATE mail_account a
SET member_id = (
    SELECT m.id
    FROM organization_member m
    WHERE m.organization_id = a.organization_id
    ORDER BY CASE m.role WHEN 'OWNER' THEN 0 WHEN 'ADMIN' THEN 1 WHEN 'MANAGER' THEN 2 ELSE 3 END,
             m.created_at ASC
    LIMIT 1
)
WHERE a.member_id IS NULL;

DELETE FROM mail_account WHERE member_id IS NULL;

ALTER TABLE mail_account ALTER COLUMN member_id SET NOT NULL;
ALTER TABLE mail_account DROP CONSTRAINT IF EXISTS mail_account_pkey;
ALTER TABLE mail_account ADD CONSTRAINT mail_account_pkey PRIMARY KEY (organization_id, member_id);
ALTER TABLE mail_account DROP CONSTRAINT IF EXISTS fk_mail_account_member;
ALTER TABLE mail_account
    ADD CONSTRAINT fk_mail_account_member
    FOREIGN KEY (organization_id, member_id) REFERENCES organization_member(organization_id, id) ON DELETE CASCADE;

-- 3. Telegram Bot 外贸客服改为团队内个人配置 (organization_id, member_id)
ALTER TABLE telegram_bot_account ADD COLUMN IF NOT EXISTS member_id uuid;

UPDATE telegram_bot_account a
SET member_id = (
    SELECT m.id
    FROM organization_member m
    WHERE m.organization_id = a.organization_id
    ORDER BY CASE m.role WHEN 'OWNER' THEN 0 WHEN 'ADMIN' THEN 1 WHEN 'MANAGER' THEN 2 ELSE 3 END,
             m.created_at ASC
    LIMIT 1
)
WHERE a.member_id IS NULL;

DELETE FROM telegram_bot_account WHERE member_id IS NULL;

ALTER TABLE telegram_bot_account ALTER COLUMN member_id SET NOT NULL;
ALTER TABLE telegram_bot_account DROP CONSTRAINT IF EXISTS telegram_bot_account_pkey;
ALTER TABLE telegram_bot_account ADD CONSTRAINT telegram_bot_account_pkey PRIMARY KEY (organization_id, member_id);
ALTER TABLE telegram_bot_account DROP CONSTRAINT IF EXISTS uq_telegram_bot_account_member;
ALTER TABLE telegram_bot_account ADD CONSTRAINT uq_telegram_bot_account_member UNIQUE (member_id);
ALTER TABLE telegram_bot_account DROP CONSTRAINT IF EXISTS fk_telegram_bot_account_member;
ALTER TABLE telegram_bot_account
    ADD CONSTRAINT fk_telegram_bot_account_member
    FOREIGN KEY (organization_id, member_id) REFERENCES organization_member(organization_id, id) ON DELETE CASCADE;

UPDATE telegram_conversation c
SET owner_member_id = COALESCE(
    (SELECT a.member_id FROM telegram_bot_account a WHERE a.organization_id = c.organization_id LIMIT 1),
    (SELECT m.id FROM organization_member m WHERE m.organization_id = c.organization_id
     ORDER BY CASE m.role WHEN 'OWNER' THEN 0 WHEN 'ADMIN' THEN 1 ELSE 2 END, m.created_at ASC LIMIT 1)
)
WHERE c.owner_member_id IS NULL;

ALTER TABLE telegram_conversation DROP CONSTRAINT IF EXISTS telegram_conversation_organization_id_chat_id_key;
CREATE UNIQUE INDEX IF NOT EXISTS ux_telegram_conversation_org_member_chat
    ON telegram_conversation (organization_id, owner_member_id, chat_id);

-- 4. 飞书机器人（Feishu / Lark）改为团队内个人配置 (organization_id, member_id)
ALTER TABLE feishu_bot_account ADD COLUMN IF NOT EXISTS member_id uuid;

UPDATE feishu_bot_account a
SET member_id = (
    SELECT m.id
    FROM organization_member m
    WHERE m.organization_id = a.organization_id
    ORDER BY CASE m.role WHEN 'OWNER' THEN 0 WHEN 'ADMIN' THEN 1 WHEN 'MANAGER' THEN 2 ELSE 3 END,
             m.created_at ASC
    LIMIT 1
)
WHERE a.member_id IS NULL;

DELETE FROM feishu_bot_account WHERE member_id IS NULL;

ALTER TABLE feishu_bot_account ALTER COLUMN member_id SET NOT NULL;
ALTER TABLE feishu_bot_account DROP CONSTRAINT IF EXISTS feishu_bot_account_pkey;
ALTER TABLE feishu_bot_account ADD CONSTRAINT feishu_bot_account_pkey PRIMARY KEY (organization_id, member_id);
ALTER TABLE feishu_bot_account DROP CONSTRAINT IF EXISTS uq_feishu_bot_account_member;
ALTER TABLE feishu_bot_account ADD CONSTRAINT uq_feishu_bot_account_member UNIQUE (member_id);
ALTER TABLE feishu_bot_account DROP CONSTRAINT IF EXISTS fk_feishu_bot_account_member;
ALTER TABLE feishu_bot_account
    ADD CONSTRAINT fk_feishu_bot_account_member
    FOREIGN KEY (organization_id, member_id) REFERENCES organization_member(organization_id, id) ON DELETE CASCADE;

UPDATE feishu_conversation c
SET owner_member_id = COALESCE(
    (SELECT a.member_id FROM feishu_bot_account a WHERE a.organization_id = c.organization_id LIMIT 1),
    (SELECT m.id FROM organization_member m WHERE m.organization_id = c.organization_id
     ORDER BY CASE m.role WHEN 'OWNER' THEN 0 WHEN 'ADMIN' THEN 1 ELSE 2 END, m.created_at ASC LIMIT 1)
)
WHERE c.owner_member_id IS NULL;

ALTER TABLE feishu_conversation DROP CONSTRAINT IF EXISTS feishu_conversation_organization_id_chat_id_key;
CREATE UNIQUE INDEX IF NOT EXISTS ux_feishu_conversation_org_member_chat
    ON feishu_conversation (organization_id, owner_member_id, chat_id);
