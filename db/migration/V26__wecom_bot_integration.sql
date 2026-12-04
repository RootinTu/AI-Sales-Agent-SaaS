CREATE TABLE wecom_bot_config (
    organization_id uuid PRIMARY KEY REFERENCES organization(id),
    bot_id varchar(128) NOT NULL,
    encrypted_secret text NOT NULL,
    ws_url varchar(500) NOT NULL DEFAULT 'wss://openws.work.weixin.qq.com',
    enabled boolean NOT NULL DEFAULT false,
    auto_import_leads boolean NOT NULL DEFAULT true,
    auto_import_knowledge boolean NOT NULL DEFAULT true,
    default_knowledge_category varchar(32) NOT NULL DEFAULT 'OTHER'
        CHECK (default_knowledge_category IN ('PRODUCT', 'PRICING', 'PLAYBOOK', 'CASE_STUDY', 'POLICY', 'OTHER')),
    default_knowledge_visibility varchar(16) NOT NULL DEFAULT 'TEAM'
        CHECK (default_knowledge_visibility IN ('TEAM', 'PRIVATE')),
    last_connected_at timestamptz,
    last_message_at timestamptz,
    last_error varchar(500),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (bot_id)
);

ALTER TABLE organization_member
    ADD COLUMN wecom_user_id varchar(128);

CREATE UNIQUE INDEX uq_org_member_wecom_user_id
    ON organization_member (organization_id, wecom_user_id)
    WHERE wecom_user_id IS NOT NULL;

CREATE TABLE wecom_import_log (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization(id),
    member_id uuid,
    wecom_user_id varchar(128) NOT NULL,
    wecom_msg_id varchar(200) NOT NULL,
    import_type varchar(24) NOT NULL CHECK (import_type IN ('LEAD', 'KNOWLEDGE')),
    filename varchar(255) NOT NULL,
    status varchar(24) NOT NULL CHECK (status IN ('PROCESSING', 'SUCCEEDED', 'FAILED')),
    summary varchar(500),
    created_at timestamptz NOT NULL,
    UNIQUE (organization_id, wecom_msg_id),
    FOREIGN KEY (organization_id, member_id) REFERENCES organization_member(organization_id, id)
);

CREATE INDEX ix_wecom_import_log_org_created
    ON wecom_import_log (organization_id, created_at DESC);
