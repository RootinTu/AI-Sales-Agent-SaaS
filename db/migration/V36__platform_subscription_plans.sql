-- V36: 平台套餐目录管理（支持自定义套餐、定价、默认配额与功能权限开关）

CREATE TABLE IF NOT EXISTS platform_subscription_plan (
    code varchar(32) PRIMARY KEY,
    name varchar(100) NOT NULL,
    description varchar(500) NOT NULL DEFAULT '',
    monthly_price numeric(12,2) NOT NULL DEFAULT 0 CHECK (monthly_price >= 0),
    yearly_price numeric(12,2) NOT NULL DEFAULT 0 CHECK (yearly_price >= 0),
    default_duration_days integer NOT NULL DEFAULT 365 CHECK (default_duration_days BETWEEN 1 AND 3650),
    default_max_members integer NOT NULL DEFAULT 50 CHECK (default_max_members BETWEEN 1 AND 10000),
    default_ai_token_budget bigint NOT NULL DEFAULT 0 CHECK (default_ai_token_budget >= 0),
    agent_mode_enabled boolean NOT NULL DEFAULT false,
    customer_service_enabled boolean NOT NULL DEFAULT false,
    sort_order integer NOT NULL DEFAULT 100,
    built_in boolean NOT NULL DEFAULT false,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- 解除激活码表上旧的硬编码三档套餐约束，允许为平台自定义套餐生成激活码
ALTER TABLE license_redemption_code
    DROP CONSTRAINT IF EXISTS license_redemption_code_plan_code_check;

-- 初始化系统内置三档基础套餐（支持平台超管修改名称、定价、默认配额与权限）
INSERT INTO platform_subscription_plan (
    code, name, description, monthly_price, yearly_price,
    default_duration_days, default_max_members, default_ai_token_budget,
    agent_mode_enabled, customer_service_enabled, sort_order, built_in, active
) VALUES
    ('STARTER', '标准版', '包含核心 CRM 客户、线索、商机、报价与合同回款管理，适合初创销售团队。', 0, 0, 365, 10, 0, false, false, 10, true, true),
    ('PRO', '专业版', '面向成长型团队，提供更高席位上限、多价格表与销售数据分析能力。', 1999, 19800, 365, 30, 0, false, false, 20, true, true),
    ('SVIP', '企业 SVIP', '旗舰版全功能套餐，解锁自主 AI Agent 工作台、企业知识库与 Telegram / 飞书智能客服。', 4999, 49800, 365, 50, 0, true, true, 30, true, true)
ON CONFLICT (code) DO NOTHING;
