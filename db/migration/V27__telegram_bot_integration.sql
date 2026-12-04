CREATE TABLE telegram_bot_account (
    organization_id uuid PRIMARY KEY REFERENCES organization(id),
    encrypted_bot_token text NOT NULL,
    bot_id varchar(64),
    bot_username varchar(128),
    bot_display_name varchar(200),
    api_base_url varchar(500) NOT NULL DEFAULT 'https://api.telegram.org',
    webhook_secret varchar(128) NOT NULL,
    webhook_url varchar(500),
    welcome_message text,
    enabled boolean NOT NULL DEFAULT false,
    polling_enabled boolean NOT NULL DEFAULT false,
    last_update_id bigint NOT NULL DEFAULT 0,
    last_sync_at timestamptz,
    last_error varchar(500),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE telegram_conversation (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization(id),
    chat_id varchar(64) NOT NULL,
    chat_type varchar(24) NOT NULL DEFAULT 'PRIVATE',
    username varchar(128),
    display_name varchar(200),
    language_code varchar(20),
    customer_id uuid,
    owner_member_id uuid,
    status varchar(24) NOT NULL DEFAULT 'UNMATCHED'
        CHECK (status IN ('UNMATCHED', 'OPEN', 'REPLIED', 'CLOSED')),
    unread_count integer NOT NULL DEFAULT 0,
    last_inbound_at timestamptz,
    last_message_at timestamptz NOT NULL,
    last_message_preview varchar(500),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, chat_id),
    FOREIGN KEY (organization_id, customer_id) REFERENCES customer(organization_id, id),
    FOREIGN KEY (organization_id, owner_member_id) REFERENCES organization_member(organization_id, id)
);

CREATE INDEX ix_tg_conversation_org_last_msg
    ON telegram_conversation (organization_id, status, last_message_at DESC);

CREATE TABLE telegram_message (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization(id),
    conversation_id uuid NOT NULL,
    telegram_message_id bigint,
    direction varchar(12) NOT NULL CHECK (direction IN ('INBOUND', 'OUTBOUND')),
    message_type varchar(24) NOT NULL DEFAULT 'TEXT',
    body_text text NOT NULL,
    attachment_name varchar(255),
    delivery_status varchar(24) NOT NULL DEFAULT 'RECEIVED'
        CHECK (delivery_status IN ('RECEIVED', 'SENDING', 'SENT', 'FAILED')),
    error_message varchar(500),
    interaction_id uuid,
    sender_member_id uuid,
    occurred_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL,
    FOREIGN KEY (organization_id, conversation_id) REFERENCES telegram_conversation(organization_id, id),
    FOREIGN KEY (organization_id, interaction_id) REFERENCES interaction(organization_id, id),
    FOREIGN KEY (organization_id, sender_member_id) REFERENCES organization_member(organization_id, id)
);

CREATE UNIQUE INDEX uq_tg_message_org_conv_mid
    ON telegram_message (organization_id, conversation_id, telegram_message_id)
    WHERE telegram_message_id IS NOT NULL;

CREATE INDEX ix_tg_message_conversation_time
    ON telegram_message (organization_id, conversation_id, occurred_at ASC);
