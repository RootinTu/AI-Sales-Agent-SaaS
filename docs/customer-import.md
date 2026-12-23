# Excel / CSV 客户批量导入使用与技术说明（v2.1.2）

> 适用版本：`v2.1.2`
> 支持格式：`.xlsx`（OpenXML 工作簿）、UTF-8 `.csv`（兼容 BOM）
> 默认限制：单文件最大 `10 MB`（`app.customer-import.max-file-bytes`），单次最多 `5,000` 行（`app.customer-import.max-rows`），单单元格最大 `2,000` 字符。

---

## 一、使用流程

```
下载导入模板 (.xlsx / .csv)
  → 填写客户资料
  → 上传文件（预览与校验，不写入正式客户表）
  → 核对可导入行、确定重复行、疑似重复行与错误行
  → 确认正式导入（幂等保护 + 审计记录）
  → 查看结果摘要并按需下载错误/跳过明细 (.xlsx / .csv)
```

---

## 二、标准列映射与校验规则

| Excel / CSV 列名 | 业务字段 | 必填 | 格式与校验规则 |
| :--- | :--- | :---: | :--- |
| `客户名称` | `name` | 是 | 最多 255 字符；文件内与组织库重复检查主键 |
| `企业官网` | `website` | 否 | 最多 500 字符 |
| `所属行业` | `industry` | 否 | 最多 120 字符 |
| `企业规模` | `employeeRange` | 否 | 最多 40 字符（如 `50-200人`） |
| `客户阶段` | `stage` | 否 | 支持中文与枚举：`初步接触(LEAD)` / `需求确认(QUALIFIED)` / `需求调研(DISCOVERY)` / `产品试用(DEMO)` / `方案确认(PROPOSAL)` / `商务谈判(NEGOTIATION)` / `已成交(WON)` / `已流失(LOST)`，默认 `LEAD` |
| `客户状态` | `status` | 否 | 支持 `有效(ACTIVE)` / `已归档(ARCHIVED)`，默认 `ACTIVE` |
| `客户来源` | `source` | 否 | 支持 `手工录入(MANUAL)` / `批量导入(IMPORT)` / `CRM(CRM)` / `对话(CHAT)` / `API(API)`，默认 `IMPORT` |
| `负责人` | `ownerMemberId` | 否 | 匹配当前组织 `ACTIVE` 成员的姓名或邮箱；留空默认当前操作人；多位同名成员报错提示改填邮箱；`SALES` 不可分配给其他成员 |
| `客户评分` | `score` | 否 | 整数 `0–100` |
| `预计价值` | `estimatedValue` | 否 | 非负十进制金额（`BigDecimal`），禁止负数 |
| `下一步动作` | `nextAction` | 否 | 最多 500 字符 |
| `下次跟进时间` | `nextFollowUpAt` | 否 | 支持 Excel 序列日期、`yyyy-MM-dd`、`yyyy-MM-dd HH:mm` 及 ISO-8601 |
| `联系人姓名` | `primaryContactName` | 否 | 最多 220 字符 |
| `联系人邮箱` | `primaryContactEmail` | 否 | 标准邮箱格式校验，最多 320 字符 |
| `联系人电话` | `primaryContactPhone` | 否 | 按文本解析，保留前导 `0`（如 `021-58881234`）与国际区号（如 `+86-13800138000`） |

---

## 三、重复客户分类与处理策略

预览阶段同时检查**文件内部重复**与**当前组织已有客户重复**，并将每行归类为 4 种状态：

1. **`VALID`（可导入）**：通过全部字段校验且无重复，默认正式导入。
2. **`EXACT_DUPLICATE`（确定重复）**：
   - 文件内部出现相同标准化名称/邮箱/电话；或
   - 与组织库现有客户名称精确匹配（忽略大小写与首尾空格），或邮箱/电话精确命中唯一已有客户。
   - **默认行为**：跳过不写入，绝不自动覆盖已有客户资料。
   - **可选显式更新模式**：用户主动勾选“启用显式更新模式”并勾选具体行号后，预览表逐行展示**字段级修改前后差异（`beforeValue → afterValue`）**；仅对显式填写的非空字段执行补全——**未填写的阶段（`stage`）、状态（`status`）、来源（`source`）、评分、价值及联系人字段一律保留原值（绝不回填 `LEAD`/`ACTIVE`/`IMPORT` 默认值），且绝不自动变更已有客户负责人**。
3. **`SUSPECTED_DUPLICATE`（疑似重复）**：
   - 去除企业常见后缀（如“有限公司/科技/集团”）及标点后重名，或同一邮箱/电话命中多位已有客户。
   - 默认跳过。仅模糊匹配可以逐行勾选“仍作为新客户导入”。精确匹配多位客户时，需要先解决客户库冲突并重新预检。
4. **`ERROR`（校验错误）**：字段缺失、格式错误或负责人无权分配，固定跳过并计入错误明细下载。

### 如何核对导入结果

预检报告列出需要检查的行。确认完成后，XLSX 和 CSV 明细按原文件行号列出最终跳过或执行失败的记录。显式更新成功和批准新增成功的行不会出现在明细中。同一行在执行时有新的冲突原因时，只保留一条记录，使用执行时的原因。

整批回滚时，所有行均标为执行失败。旧版已完成任务没有保存逐行结果，无法判断是否成功的重复行会标为“历史预检记录（执行结果未知）”，请先核对客户档案再决定是否重试。

---

## 四、事务、幂等与安全防护

- **接口清单**：
  - `GET /api/v1/customers/import/template?format=xlsx|csv`
  - `POST /api/v1/customers/import/preview`（`multipart/form-data`，仅写入 `customer_import_job` 临时任务，不写入 `customer` 表）
  - `GET /api/v1/customers/import/{id}/rows?status=ALL|VALID|EXACT_DUPLICATE|SUSPECTED_DUPLICATE|ERROR&page=0&size=50`（服务端全量分页与状态筛选，支持处理超出前 200 行的所有疑似重复与更新行）
  - `POST /api/v1/customers/import/confirm`
  - `GET /api/v1/customers/import/{id}`
  - `GET /api/v1/customers/import/{id}/errors?format=xlsx|csv`
- **防重复提交、租约与并发保护**：
  - 幂等键（`confirm_idempotency_key`，组织级唯一索引 `uq_customer_import_confirm_key`）严格绑定 `job_id` 与确认请求内容摘要（`confirm_request_hash`）：相同任务、相同参数重复提交返回已提交结果不重复入库；**跨任务或变更参数复用同一幂等键返回 `409 Conflict`**。
  - 正式执行前通过 `claimJobForConfirm`（`WHERE status = 'PREVIEWED' AND expires_at > now` + `version + 1` + 写入 `lease_expires_at` 租约）原子认领，批量处理每 200 行通过独立事务续租；定时清理任务绝不删除有效租约的 `PROCESSING` 任务，仅将租约过期的僵尸 `PROCESSING` 回收为 `FAILED`。
  - 业务事务内通过组织级事务咨询锁（`pg_advisory_xact_lock`）串行化并发导入，写入前对 `VALID` 与已批准的 `SUSPECTED_DUPLICATE` 一律重新检查最新精确重复，杜绝并发竞态创建重复客户。
  - 更新已有客户时携带预览快照 `expectedVersion`，配合 `CustomerService.updateCustomerWithExpectedVersion` 与 `@Version` 乐观锁，预览后若被其他成员修改则抛出版本冲突拒绝静默覆盖。
- **单事务原子提交与回滚一致性**：客户写入与 `finishJob('COMPLETED')`（约束 `AND status = 'PROCESSING'`）处于同一数据库事务中提交，并强制校验 `finishJob` 影响行数 `== 1`；若影响行数不为 1 或提交前发生异常，全部客户写入原子回滚后在独立事务标记 `FAILED`；一旦业务与 `COMPLETED` 事务提交成功，后续审计日志采用容错写入，绝不再将已入库任务误标为 `FAILED`。
- **文件与导出安全**：
  - 严格校验扩展名与 ZIP 文件头签名（`PK\x03\x04`），限制解压总字节（防 ZIP 炸弹）与 XML 实体扩展（禁用 XXE）。
  - 不解析/不执行任何 Excel 公式、宏或外部链接。
  - 所有 CSV/Excel 导出单元格（含客户列表、错误明细、销售预测、效果分析）对 `=`, `+`, `-`, `@`, `\t`, `\r` 开头内容自动加前置单引号 `'`，防止 CSV/Excel 公式注入。
  - 预览任务默认 2 小时过期，由定时清理任务自动回收，日志不输出完整客户隐私数据。
