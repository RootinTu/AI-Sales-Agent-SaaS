ALTER TABLE telegram_message
    ADD COLUMN IF NOT EXISTS sender_display_name varchar(200),
    ADD COLUMN IF NOT EXISTS sender_username varchar(128),
    ADD COLUMN IF NOT EXISTS reply_to_telegram_message_id bigint;
