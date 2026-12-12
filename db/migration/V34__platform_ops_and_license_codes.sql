-- V34: 平台超管标记、租户套餐有效期与席位上限、套餐兑换码（激活码）表

ALTER TABLE app_user
    ADD COLUMN IF NOT EXISTS is_platform_admin boolean NOT NULL DEFAULT false;

ALTER TABLE organization
    ADD COLUMN IF NOT EXISTS plan_expires_at timestamptz;

ALTER TABLE organization
    ADD COLUMN IF NOT EXISTS max_members integer NOT NULL DEFAULT 50;

CREATE TABLE IF NOT EXISTS license_redemption_code (
    id uuid PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    plan_code varchar(32) NOT NULL CHECK (plan_code IN ('STARTER', 'PRO', 'SVIP')),
    duration_days integer NOT NULL CHECK (duration_days > 0 AND duration_days <= 3650),
    max_members integer NOT NULL DEFAULT 50 CHECK (max_members > 0 AND max_members <= 10000),
    status varchar(24) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'REDEEMED', 'REVOKED')),
    note varchar(255),
    created_by_user_id uuid REFERENCES app_user(id),
    redeemed_organization_id uuid REFERENCES organization(id),
    redeemed_by_user_id uuid REFERENCES app_user(id),
    redeemed_at timestamptz,
    expires_at timestamptz,
    created_at timestamptz NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_license_code_status_created
    ON license_redemption_code (status, created_at DESC);
