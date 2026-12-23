-- V40: 客户稳定排序游标导出索引及审计事件流式导出结果约束（纯增量向后兼容）

-- 客户稳定排序与游标导出组合索引
CREATE INDEX IF NOT EXISTS ix_customer_org_updated_id
    ON customer (organization_id, updated_at DESC, id DESC)
    WHERE deleted_at IS NULL;

-- 扩展审计事件结果状态以支持流式导出真实生命周期
ALTER TABLE audit_event DROP CONSTRAINT IF EXISTS ck_audit_result;
ALTER TABLE audit_event ADD CONSTRAINT ck_audit_result
    CHECK (result IN ('STARTED', 'SUCCEEDED', 'FAILED', 'INTERRUPTED', 'DENIED'));
