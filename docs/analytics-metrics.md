# 销售预测与效果分析指标口径文档（v2.1.2）

> 适用版本：`v2.1.2`
> 统计原则：所有财务金额、商机管道与经营指标均由 Java 业务服务 + PostgreSQL 聚合计算完成；金额统一采用 `BigDecimal` / `NUMERIC(19,2)`；绝不使用大模型计算金额，绝不编造缺失的节省工时或 ROI。

---

## 一、统一时空与权限规则

1. **业务时区**：默认读取当前 `organization.timezone`（缺省为 `Asia/Shanghai`）。所有周期边界（如本月、本季度、本年度、今日、近 7 天、近 30 天、自定义日期）均按该时区的日初 `[startDate 00:00:00, endDate+1 00:00:00)` 左闭右开区间换算为 `timestamptz` 进行聚合。
2. **多租户隔离**：所有查询强制过滤 `organization_id = #{organizationId}` 且排除软删除记录（`deleted_at IS NULL`）。
3. **成员范围控制**：
   - `OWNER` / `ADMIN` / `MANAGER` / `VIEWER`：可查看当前组织全团队或指定有效成员的聚合结果（目标写入仅限 `OWNER`/`ADMIN`/`MANAGER`）。
   - `SALES`：默认仅查看本人负责的记录；若显式传入他人 `ownerId`，后端返回 `403 Forbidden`。
4. **多币种隔离**：销售预测按单币种汇总（默认 `CNY`），绝不将不同币种金额直接相加；存在其他币种商机时返回 `availableCurrencies` 与 `excludedOtherCurrencyCount` 供切换核对。

---

## 二、销售预测指标口径（`/api/v1/forecast/*`）

### 2.1 商机范围与状态

- **有效商机**：`opportunity.deleted_at IS NULL` 且关联客户 `customer.deleted_at IS NULL`。
- **已赢单时间口径**：`COALESCE(o.closed_at, 最新 to_stage='WON' 的 opportunity_event.created_at)`。**严禁**使用普通 `updated_at` 充当成交时间；缺少成交时间的赢单计入 `missingWonDateCount` 并在页面提示统计缺口。
- **未关闭商机**：`status = 'OPEN'` 且 `expected_close_date BETWEEN startDate AND endDate`；缺少预计成交日期的未关闭商机不计入本周期管道，并计入 `missingCloseDateOpenCount` 提示缺口。
- **已输单商机**：`status = 'LOST'` 独立汇总到 `lostAmount` 供复盘参考，**绝不参与**承诺预测、最佳情况、未关闭管道或加权管道计算。

### 2.2 核心公式

| 指标 | 字段名 | 计算口径 | 边界规则 |
| :--- | :--- | :--- | :--- |
| 销售目标 | `targetAmount` | 优先取本周期企业团队目标（`TEAM_CONFIGURED`）；未配置团队目标时汇总成员个人目标（`SUM_OF_OWNERS`），避免双重累计；按个人筛选时取个人目标（`OWNER_CONFIGURED`） | 未配置时返回 `null`，前端显示“未设置目标” |
| 已赢单金额 | `wonAmount` | 周期内 `status = 'WON'` 且有效成交时间落入区间的 `SUM(amount)` | 不重复进入未关闭管道 |
| 承诺金额 | `commitAmount` | 周期内 `status = 'OPEN'` 且 `forecastCategory = 'COMMIT'` 的 `SUM(amount)` | — |
| 最佳情况金额 | `bestCaseAmount` | 周期内 `status = 'OPEN'` 且 `forecastCategory IN ('COMMIT', 'BEST_CASE')` 的 `SUM(amount)` | 包含 COMMIT 与 BEST_CASE |
| 未关闭管道总额 | `openPipelineAmount` | 周期内全部 `status = 'OPEN'` 有效商机 `SUM(amount)` | — |
| 加权销售管道 | `weightedPipelineAmount` | 周期内 `status = 'OPEN'` 有效商机 `SUM(amount * probability / 100.0)` | 保留 2 位小数（`HALF_UP`） |
| 实际目标完成率 | `actualAttainmentRate` | `wonAmount / targetAmount × 100%` | 目标未配置或 ≤ 0 时返回 `null`（无 `NaN`/`Infinity`）；允许 > 100% |
| 预测目标完成率 | `forecastAttainmentRate` | `(wonAmount + commitAmount) / targetAmount × 100%` | 同上 |
| 剩余实际目标缺口 | `remainingTargetGap` | `targetAmount - wonAmount` | 超额完成时为负值 |
| 预测目标缺口 | `forecastGap` | `targetAmount - (wonAmount + commitAmount)` | 超额完成时为负值 |
| 管道覆盖率 | `pipelineCoverageRatio` | `openPipelineAmount / remainingTargetGap` | 仅在目标已配置且 `remainingTargetGap > 0` 时计算；否则返回 `null` |

---

## 三、效果分析指标口径（`/api/v1/analytics/*`）

### 3.1 四组核心指标

1. **销售经营指标（`sales`）**：
   - `newLeadsCount`：区间内新建线索数（`customer` 表中 `stage = 'LEAD'` 或 `attributes->>'leadOrigin' = 'true'`）。
   - `newCustomersCount`：区间内新建有效客户数。
   - `newOpportunitiesCount`：区间内新建有效商机数。
   - `wonAmount` / `lostCount`：按有效关闭时间落入区间的赢单金额 / 输单数量；`wonAmount` 按单币种隔离统计（默认 `CNY`，支持切换 `currency` 参数），绝不将多币种直接相加，同时披露 `excludedOtherCurrencyWonCount`。
   - `signedContractAmount`：`sales_contract` 中 `status IN ('SIGNED', 'COMPLETED')` 且 `signed_on` 落入区间的合同总额。
   - `receivedAmount`：`sales_receipt` 中 `received_on` 落入区间的实收金额。
   - `overdueReceivableAmount`：`sales_payment_plan` 中 `due_on < today` 的未收余额（`GREATEST(plan.amount - SUM(receipt.amount), 0)`）。

2. **AI 使用指标（`aiUsage`）**：
   - `agentRunCount` / `agentSucceededCount`（`COMPLETED` + `PARTIALLY_COMPLETED`）/ `agentFailedCount`（`FAILED`）/ `agentSuccessRate`。
   - `toolCallCount`：`tool_invocation` 真实调用次数。
   - `approvalRequestedCount` / `approvalApprovedCount` / `approvalRejectedCount`：`approval` 真实记录统计。
   - `totalTokens` / `inputTokens` / `outputTokens`：`model_call` 中 `status = 'SUCCEEDED'` 的累计 Token（按 `mc.member_id` 归属成员）。
   - `avgRunDurationMs`：`agent_run` 已完成任务的平均执行耗时（毫秒）。

3. **销售触达指标（`outreach`）**：
   - `followUpCreatedCount` / `followUpCompletedCount`（仅 `follow_up.status = 'COMPLETED'` 且 `completed_at` 落入区间）。
   - `successfulOutreachCount`：仅统计 `mail_message` 中 `direction = 'OUTBOUND' AND status = 'SENT'` 的实际发送成功记录；**草稿、待审批、发送失败绝不计入**。
   - `repliedOutreachCount`：本周期成功发出的外发邮件中，在同 `thread_id` 下收到至少 1 封后续有效客户回复（`direction = 'INBOUND' AND status IN ('RECEIVED', 'HANDLED', 'REPLIED') AND inbound.occurred_at > outbound.occurred_at`，**含跨周期收到的后续回复**）的去重外发邮件数。
   - `validReplyCount`：本周期内实际收到的有效客户回信总数（同一外发收到多封回复时如实计为多封回信量，但绝不作为回复率分子）。
   - `replyRate`：`repliedOutreachCount / successfulOutreachCount × 100%`（按外发队列归因，**恒在 0%–100%**，杜绝一封外发收到 3 封回复时出现 300%）。
   - `suggestionAdoptionRate`：`approvalApprovedCount / approvalRequestedCount × 100%`。

4. **效率与成本指标（`efficiency`）**：
   - `modelCostAmount` & `costByCurrency`：仅当周期内全部有成本记录的 `model_call` 同属单一币种时直接汇总展示；若包含多种币种，则 `costStatus = 'MULTI_CURRENCY'`、`modelCostAmount = null`，并通过 `costByCurrency` 按币种分项披露，**绝不跨币种相加**；无成本记录时 `costStatus = 'UNAVAILABLE'`。
   - `avgCostPerAgentRun` / `avgCostPerOutreach`：仅当单一币种 `modelCostAmount` 存在且对应分母 > 0 时计算。
   - `savedHours` / `roi`：由于当前系统尚未持久化真实人工工时基准与活动成本核算表，服务端明确返回 `null` 与 `NOT_CONFIGURED` 状态，并在 `explanation` 中披露原因；**禁止编造估算工时或 ROI 倍数**。

### 3.2 可追溯五阶段转化漏斗与真实下钻（`/api/v1/analytics/funnel` & `/funnel/details`）

漏斗严禁拼接 5 个互不相关的总数，也**严禁**将 `agent_run.processed_count` 直接等同于去重后的识别机会数。统一以区间内授权范围的去重 `(agent_run.id, customer.id)` 为同一统计队列（Cohort）：

1. **识别销售机会（`IDENTIFIED`）**：区间内权限范围 `agent_run` 关联的 `follow_up` 与 `action_request` 去重 `(run_id, customer_id)` 实体总数。
2. **生成跟进建议（`SUGGESTED`）**：上述队列中生成了关联 `action_request` 的去重机会数。
3. **人工审批通过（`APPROVED`）**：上述队列中存在 `approval.status = 'APPROVED'` 的去重机会数。
4. **实际发送成功（`SENT`）**：上述队列中审批通过且 `mail_message(OUTBOUND/SENT)` 实际发出的去重机会数。
5. **客户有效回复（`REPLIED`）**：上述队列中成功外发后在同 `thread_id` 下获得后续有效 `INBOUND` 回复的去重机会数（含跨周期后续回复）。

点击任一漏斗阶段均通过 `GET /api/v1/analytics/funnel/details?stage=...` 保留当前时间区间、负责人及权限范围展示真实关联明细（例如点击“人工审批通过”展示对应 `APPROVED` 关联记录，不跳转到仅展示 `PENDING` 的待审批队列）。无 `action_request_id` 关联的手工外发邮件单独计入 `excludedUnlinkedOutreachCount` 披露。

---

## 四、CSV 与 XLSX 导出范围说明

| 报表 | XLSX 导出内容（流式多 Sheet） | CSV 导出内容（流式 UTF-8 BOM） |
| :--- | :--- | :--- |
| 销售预测 | `销售预测汇总` + `团队成员预测` + `商机明细`（授权范围全量流式，无 5,000 行截断） | 授权范围全量计入预测的`商机明细` |
| 效果分析 | `效果分析总览` + `动作转化漏斗` + `每日趋势` + `模型用量明细`（按币种分组） | `效果分析总览` 四维指标表 |
| 客户列表 | `客户列表`（授权范围全量流式，无 20,000 行截断）+ `导出说明` | 授权范围全量匹配`客户列表` |
| 客户导入错误明细 | `导入错误与跳过明细` | `导入错误与跳过明细` |
