-- V31: 个人专属配置改为绑定 user_id（登录账号），切换团队时自动跟随本人保留，不再丢失。
-- 发件邮箱(email_configuration)继续保留团队级共享。

-- 1. 个人 AI 模型配置绑定 user_id
ALTER TABLE member_ai_model_configuration ADD COLUMN IF NOT EXISTS user_id uuid;

UPDATE member_ai_model_configuration c
SET user_id = m.user_id
FROM organization_member m
WHERE m.organization_id = c.organization_id
  AND m.id = c.member_id
  AND c.user_id IS NULL;

DELETE FROM member_ai_model_configuration WHERE user_id IS NULL;

-- 若同一用户在多团队各存过一条，保留最近更新的一条作为个人主配置
DELETE FROM member_ai_model_configuration a
USING member_ai_model_configuration b
WHERE a.user_id = b.user_id
  AND a.member_id <> b.member_id
  AND (a.updated_at < b.updated_at OR (a.updated_at = b.updated_at AND a.member_id::text < b.member_id::text));

ALTER TABLE member_ai_model_configuration ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE member_ai_model_configuration DROP CONSTRAINT IF EXISTS uq_member_ai_model_user;
ALTER TABLE member_ai_model_configuration ADD CONSTRAINT uq_member_ai_model_user UNIQUE (user_id);
ALTER TABLE member_ai_model_configuration DROP CONSTRAINT IF EXISTS fk_member_ai_model_user;
ALTER TABLE member_ai_model_configuration
    ADD CONSTRAINT fk_member_ai_model_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;

-- 2. 个人 IMAP 收信箱绑定 user_id
ALTER TABLE mail_account ADD COLUMN IF NOT EXISTS user_id uuid;

UPDATE mail_account a
SET user_id = m.user_id
FROM organization_member m
WHERE m.organization_id = a.organization_id
  AND m.id = a.member_id
  AND a.user_id IS NULL;

DELETE FROM mail_account WHERE user_id IS NULL;

DELETE FROM mail_account a
USING mail_account b
WHERE a.user_id = b.user_id
  AND (a.organization_id <> b.organization_id OR a.member_id <> b.member_id)
  AND (a.updated_at < b.updated_at OR (a.updated_at = b.updated_at AND a.member_id::text < b.member_id::text));

ALTER TABLE mail_account ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE mail_account DROP CONSTRAINT IF EXISTS uq_mail_account_user;
ALTER TABLE mail_account ADD CONSTRAINT uq_mail_account_user UNIQUE (user_id);
ALTER TABLE mail_account DROP CONSTRAINT IF EXISTS fk_mail_account_user;
ALTER TABLE mail_account
    ADD CONSTRAINT fk_mail_account_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;

-- 3. 个人 Telegram Bot 绑定 user_id
ALTER TABLE telegram_bot_account ADD COLUMN IF NOT EXISTS user_id uuid;

UPDATE telegram_bot_account a
SET user_id = m.user_id
FROM organization_member m
WHERE m.organization_id = a.organization_id
  AND m.id = a.member_id
  AND a.user_id IS NULL;

DELETE FROM telegram_bot_account WHERE user_id IS NULL;

DELETE FROM telegram_bot_account a
USING telegram_bot_account b
WHERE a.user_id = b.user_id
  AND (a.organization_id <> b.organization_id OR a.member_id <> b.member_id)
  AND (a.updated_at < b.updated_at OR (a.updated_at = b.updated_at AND a.member_id::text < b.member_id::text));

ALTER TABLE telegram_bot_account ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE telegram_bot_account DROP CONSTRAINT IF EXISTS uq_telegram_bot_account_user;
ALTER TABLE telegram_bot_account ADD CONSTRAINT uq_telegram_bot_account_user UNIQUE (user_id);
ALTER TABLE telegram_bot_account DROP CONSTRAINT IF EXISTS fk_telegram_bot_account_user;
ALTER TABLE telegram_bot_account
    ADD CONSTRAINT fk_telegram_bot_account_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;

-- 4. 个人飞书机器人绑定 user_id
ALTER TABLE feishu_bot_account ADD COLUMN IF NOT EXISTS user_id uuid;

UPDATE feishu_bot_account a
SET user_id = m.user_id
FROM organization_member m
WHERE m.organization_id = a.organization_id
  AND m.id = a.member_id
  AND a.user_id IS NULL;

DELETE FROM feishu_bot_account WHERE user_id IS NULL;

DELETE FROM feishu_bot_account a
USING feishu_bot_account b
WHERE a.user_id = b.user_id
  AND (a.organization_id <> b.organization_id OR a.member_id <> b.member_id)
  AND (a.updated_at < b.updated_at OR (a.updated_at = b.updated_at AND a.member_id::text < b.member_id::text));

ALTER TABLE feishu_bot_account ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE feishu_bot_account DROP CONSTRAINT IF EXISTS uq_feishu_bot_account_user;
ALTER TABLE feishu_bot_account ADD CONSTRAINT uq_feishu_bot_account_user UNIQUE (user_id);
ALTER TABLE feishu_bot_account DROP CONSTRAINT IF EXISTS fk_feishu_bot_account_user;
ALTER TABLE feishu_bot_account
    ADD CONSTRAINT fk_feishu_bot_account_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;
