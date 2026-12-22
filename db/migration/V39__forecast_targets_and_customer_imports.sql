-- V39: 销售目标配置表、客户批量导入任务表及预测/分析查询索引（纯增量向后兼容）

CREATE TABLE IF NOT EXISTS sales_target (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organization(id),
    scope_type varchar(16) NOT NULL CHECK (scope_type IN ('TEAM', 'OWNER')),
    owner_member_id uuid,
    period_type varchar(16) NOT NULL CHECK (period_type IN ('MONTH', 'QUARTER', 'YEAR')),
    period_key varchar(16) NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL CHECK (period_end >= period_start),
    target_amount numeric(19, 2) NOT NULL CHECK (target_amount > 0),
    currency char(3) NOT NULL DEFAULT 'CNY' CHECK (currency ~ '^[A-Z]{3}$'),
    created_by_member_id uuid NOT NULL,
    updated_by_member_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT fk_sales_target_owner
        FOREIGN KEY (organization_id, owner_member_id)
        REFERENCES organization_member (organization_id, id),
    CONSTRAINT fk_sales_target_created_by
        FOREIGN KEY (organization_id, created_by_member_id)
        REFERENCES organization_member (organization_id, id),
    CONSTRAINT fk_sales_target_updated_by
        FOREIGN KEY (organization_id, updated_by_member_id)
        REFERENCES organization_member (organization_id, id),
    CONSTRAINT ck_sales_target_scope_owner CHECK (
        (scope_type = 'TEAM' AND owner_member_id IS NULL)
        OR (scope_type = 'OWNER' AND owner_member_id IS NOT NULL)
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_target_team
    ON sales_target (organization_id, period_type, period_key, currency)
    WHERE scope_type = 'TEAM';

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_target_owner
    ON sales_target (organization_id, owner_member_id, period_type, period_key, currency)
    WHERE scope_type = 'OWNER';

CREATE INDEX IF NOT EXISTS ix_sales_target_org_period
    ON sales_target (organization_id, period_type, period_key, currency);

CREATE TABLE IF NOT EXISTS customer_import_job (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organization(id),
    created_by_member_id uuid NOT NULL,
    filename varchar(255) NOT NULL,
    file_sha256 char(64) NOT NULL,
    status varchar(24) NOT NULL DEFAULT 'PREVIEWED'
        CHECK (status IN ('PREVIEWED', 'PROCESSING', 'COMPLETED', 'FAILED', 'EXPIRED')),
    total_rows integer NOT NULL DEFAULT 0 CHECK (total_rows >= 0),
    valid_rows integer NOT NULL DEFAULT 0 CHECK (valid_rows >= 0),
    exact_duplicate_rows integer NOT NULL DEFAULT 0 CHECK (exact_duplicate_rows >= 0),
    suspected_duplicate_rows integer NOT NULL DEFAULT 0 CHECK (suspected_duplicate_rows >= 0),
    error_rows integer NOT NULL DEFAULT 0 CHECK (error_rows >= 0),
    imported_count integer NOT NULL DEFAULT 0 CHECK (imported_count >= 0),
    updated_count integer NOT NULL DEFAULT 0 CHECK (updated_count >= 0),
    skipped_count integer NOT NULL DEFAULT 0 CHECK (skipped_count >= 0),
    failed_count integer NOT NULL DEFAULT 0 CHECK (failed_count >= 0),
    preview_payload jsonb NOT NULL DEFAULT '{}'::jsonb,
    result_summary jsonb NOT NULL DEFAULT '{}'::jsonb,
    confirm_idempotency_key varchar(128),
    confirm_request_hash char(64),
    lease_expires_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    confirmed_at timestamptz,
    completed_at timestamptz,
    expires_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT fk_customer_import_creator
        FOREIGN KEY (organization_id, created_by_member_id)
        REFERENCES organization_member (organization_id, id),
    CONSTRAINT ck_customer_import_preview_object CHECK (jsonb_typeof(preview_payload) = 'object'),
    CONSTRAINT ck_customer_import_result_object CHECK (jsonb_typeof(result_summary) = 'object')
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_customer_import_confirm_key
    ON customer_import_job (organization_id, confirm_idempotency_key)
    WHERE confirm_idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_customer_import_org_created
    ON customer_import_job (organization_id, created_at DESC);

CREATE INDEX IF NOT EXISTS ix_customer_import_expires
    ON customer_import_job (status, expires_at);

-- 预测与效果分析增量查询索引
CREATE INDEX IF NOT EXISTS ix_opportunity_org_closed_at
    ON opportunity (organization_id, status, closed_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS ix_opportunity_org_owner_status_close
    ON opportunity (organization_id, owner_member_id, status, expected_close_date)
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS ix_customer_org_lower_name
    ON customer (organization_id, lower(btrim(name)))
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS ix_action_request_org_created
    ON action_request (organization_id, created_at DESC);

CREATE INDEX IF NOT EXISTS ix_approval_org_requested
    ON approval (organization_id, requested_at DESC);

CREATE INDEX IF NOT EXISTS ix_model_call_org_started
    ON model_call (organization_id, started_at DESC);
