-- V32: 解耦默认 AI 模型与自主 Agent 专用模型的存储约束，允许单独保存其中任意一项而互不阻断。

-- 1. 个人专属配置表 member_ai_model_configuration 允许默认模型字段为空（支持仅保存自主 Agent 专用模型）
ALTER TABLE member_ai_model_configuration
    ALTER COLUMN provider DROP NOT NULL,
    ALTER COLUMN model_name DROP NOT NULL,
    ALTER COLUMN base_url DROP NOT NULL,
    ALTER COLUMN encrypted_api_key DROP NOT NULL;

ALTER TABLE member_ai_model_configuration DROP CONSTRAINT IF EXISTS ck_member_ai_model_provider;
ALTER TABLE member_ai_model_configuration
    ADD CONSTRAINT ck_member_ai_model_provider
    CHECK (provider IS NULL OR provider IN ('QWEN', 'VOLCENGINE_ARK', 'OPENAI_COMPATIBLE'));

ALTER TABLE member_ai_model_configuration DROP CONSTRAINT IF EXISTS ck_member_ai_model_name_not_blank;
ALTER TABLE member_ai_model_configuration
    ADD CONSTRAINT ck_member_ai_model_name_not_blank
    CHECK (model_name IS NULL OR btrim(model_name) <> '');

ALTER TABLE member_ai_model_configuration DROP CONSTRAINT IF EXISTS ck_member_ai_model_base_url_not_blank;
ALTER TABLE member_ai_model_configuration
    ADD CONSTRAINT ck_member_ai_model_base_url_not_blank
    CHECK (base_url IS NULL OR btrim(base_url) <> '');

ALTER TABLE member_ai_model_configuration DROP CONSTRAINT IF EXISTS ck_member_ai_model_key_not_blank;
ALTER TABLE member_ai_model_configuration
    ADD CONSTRAINT ck_member_ai_model_key_not_blank
    CHECK (encrypted_api_key IS NULL OR btrim(encrypted_api_key) <> '');

-- 2. 团队兜底配置表 ai_model_configuration 保持同等对称约束
ALTER TABLE ai_model_configuration
    ALTER COLUMN provider DROP NOT NULL,
    ALTER COLUMN model_name DROP NOT NULL,
    ALTER COLUMN base_url DROP NOT NULL,
    ALTER COLUMN encrypted_api_key DROP NOT NULL;

ALTER TABLE ai_model_configuration DROP CONSTRAINT IF EXISTS ck_ai_model_provider;
ALTER TABLE ai_model_configuration
    ADD CONSTRAINT ck_ai_model_provider
    CHECK (provider IS NULL OR provider IN ('QWEN', 'VOLCENGINE_ARK', 'OPENAI_COMPATIBLE'));

ALTER TABLE ai_model_configuration DROP CONSTRAINT IF EXISTS ck_ai_model_name_not_blank;
ALTER TABLE ai_model_configuration
    ADD CONSTRAINT ck_ai_model_name_not_blank
    CHECK (model_name IS NULL OR btrim(model_name) <> '');

ALTER TABLE ai_model_configuration DROP CONSTRAINT IF EXISTS ck_ai_model_base_url_not_blank;
ALTER TABLE ai_model_configuration
    ADD CONSTRAINT ck_ai_model_base_url_not_blank
    CHECK (base_url IS NULL OR btrim(base_url) <> '');

ALTER TABLE ai_model_configuration DROP CONSTRAINT IF EXISTS ck_ai_model_key_not_blank;
ALTER TABLE ai_model_configuration
    ADD CONSTRAINT ck_ai_model_key_not_blank
    CHECK (encrypted_api_key IS NULL OR btrim(encrypted_api_key) <> '');
