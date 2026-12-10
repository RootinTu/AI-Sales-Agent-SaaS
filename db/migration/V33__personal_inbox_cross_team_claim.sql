-- V33: 允许同一用户跨团队将个人收件箱中尚未绑定客户的 Telegram / 飞书会话安全迁移认领到当前团队，
-- 将子消息表的 (organization_id, conversation_id) 复合外键调整为 DEFERRABLE INITIALLY DEFERRED，
-- 从而在同一事务中原子更新会话归属与消息归属并满足全部租户完整性约束。

DO $$
DECLARE
    fk_name text;
BEGIN
    SELECT con.conname INTO fk_name
    FROM pg_constraint con
    JOIN pg_class rel ON rel.oid = con.conrelid
    JOIN pg_class ref ON ref.oid = con.confrelid
    JOIN pg_namespace ns ON ns.oid = rel.relnamespace
    WHERE ns.nspname = current_schema()
      AND con.contype = 'f'
      AND rel.relname = 'telegram_message'
      AND ref.relname = 'telegram_conversation'
    LIMIT 1;

    IF fk_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE telegram_message DROP CONSTRAINT %I', fk_name);
    END IF;
END $$;

ALTER TABLE telegram_message
    ADD CONSTRAINT fk_telegram_message_conversation
    FOREIGN KEY (organization_id, conversation_id)
    REFERENCES telegram_conversation (organization_id, id)
    DEFERRABLE INITIALLY DEFERRED;

DO $$
DECLARE
    fk_name text;
BEGIN
    SELECT con.conname INTO fk_name
    FROM pg_constraint con
    JOIN pg_class rel ON rel.oid = con.conrelid
    JOIN pg_class ref ON ref.oid = con.confrelid
    JOIN pg_namespace ns ON ns.oid = rel.relnamespace
    WHERE ns.nspname = current_schema()
      AND con.contype = 'f'
      AND rel.relname = 'feishu_message'
      AND ref.relname = 'feishu_conversation'
    LIMIT 1;

    IF fk_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE feishu_message DROP CONSTRAINT %I', fk_name);
    END IF;
END $$;

ALTER TABLE feishu_message
    ADD CONSTRAINT fk_feishu_message_conversation
    FOREIGN KEY (organization_id, conversation_id)
    REFERENCES feishu_conversation (organization_id, id)
    DEFERRABLE INITIALLY DEFERRED;
