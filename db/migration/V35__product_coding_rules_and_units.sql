-- V35: 团队级产品编码规则与计量单位管理

CREATE TABLE IF NOT EXISTS sales_product_code_rule (
    organization_id uuid PRIMARY KEY REFERENCES organization(id),
    enabled boolean NOT NULL DEFAULT false,
    prefix varchar(16) NOT NULL DEFAULT 'PRD',
    date_format varchar(16) NOT NULL DEFAULT 'NONE'
        CHECK (date_format IN ('NONE', 'YYYY', 'YYYYMM', 'YYYYMMDD')),
    separator varchar(4) NOT NULL DEFAULT '-'
        CHECK (separator IN ('', '-', '_', '.')),
    sequence_length integer NOT NULL DEFAULT 4
        CHECK (sequence_length BETWEEN 2 AND 8),
    next_sequence bigint NOT NULL DEFAULT 1
        CHECK (next_sequence >= 1),
    allow_manual_override boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE IF NOT EXISTS sales_product_unit (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization(id),
    code varchar(30) NOT NULL,
    name varchar(30) NOT NULL,
    symbol varchar(16) NOT NULL DEFAULT '',
    sort_order integer NOT NULL DEFAULT 100,
    is_default boolean NOT NULL DEFAULT false,
    active boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organization_id, name),
    UNIQUE (organization_id, code)
);

CREATE INDEX IF NOT EXISTS ix_sales_product_unit_org_sort
    ON sales_product_unit (organization_id, sort_order ASC, name ASC);

-- 为存量团队初始化常用计量单位（可自由编辑、停用或增删）
INSERT INTO sales_product_unit (id, organization_id, code, name, symbol, sort_order, is_default, active, updated_at)
SELECT gen_random_uuid(), o.id, v.code, v.name, v.symbol, v.sort_order, v.is_default, true, clock_timestamp()
FROM organization o
CROSS JOIN (VALUES
    ('ITEM', '项', '', 10, true),
    ('PCS', '个', 'pcs', 20, false),
    ('UNIT', '台', 'unit', 30, false),
    ('SET', '套', 'set', 40, false),
    ('PIECE', '件', 'pc', 50, false),
    ('BOX', '箱', 'box', 60, false),
    ('KG', '千克', 'kg', 70, false),
    ('METER', '米', 'm', 80, false),
    ('MAN_DAY', '人天', 'd', 90, false),
    ('YEAR', '年', 'yr', 100, false)
) AS v(code, name, symbol, sort_order, is_default)
ON CONFLICT DO NOTHING;
