import {
  ArrowClockwise,
  ArrowUp,
  CalendarBlank,
  ChartLineUp,
  ClockCounterClockwise,
  DownloadSimple,
  SpinnerGap,
  WarningCircle,
} from '@phosphor-icons/react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useMemo, useRef, useState } from 'react'
import {
  exportAnalyticsReport,
  getAnalyticsAgentUsage,
  getAnalyticsFunnel,
  getAnalyticsFunnelDetails,
  getAnalyticsOverview,
  getAnalyticsTrends,
  type AnalyticsFunnelStageCode,
  type AnalyticsQuery,
  type AnalyticsRangePreset,
} from '../api/analytics-api'
import { getCustomerOwners } from '../api/customers-api'
import { useIsGuest } from '../auth/use-auth'
import { DemoPageHeader } from '../components/layout/DemoPageHeader'

const presets: Array<{ value: AnalyticsRangePreset; label: string }> = [
  { value: 'TODAY', label: '今日' },
  { value: 'LAST_7_DAYS', label: '近 7 天' },
  { value: 'LAST_30_DAYS', label: '近 30 天' },
  { value: 'THIS_MONTH', label: '本月' },
  { value: 'THIS_QUARTER', label: '本季度' },
  { value: 'CUSTOM', label: '自定义' },
]

const funnelStageLabels: Record<string, string> = {
  IDENTIFIED: '识别销售机会',
  SUGGESTED: '生成跟进建议',
  APPROVED: '人工审批通过',
  SENT: '实际发送成功',
  REPLIED: '客户有效回复',
}

const demoWeeklyActivity = [
  { label: '周一', value: 42, contacts: 18 },
  { label: '周二', value: 68, contacts: 27 },
  { label: '周三', value: 54, contacts: 22 },
  { label: '周四', value: 82, contacts: 34 },
  { label: '周五', value: 73, contacts: 29 },
  { label: '周六', value: 28, contacts: 11 },
  { label: '周日', value: 35, contacts: 14 },
]

const demoFunnel = [
  { label: '识别机会', value: 148, rate: '100%' },
  { label: '生成建议', value: 86, rate: '58.1%' },
  { label: '人工批准', value: 62, rate: '72.1%' },
  { label: '成功触达', value: 54, rate: '87.1%' },
  { label: '获得回复', value: 17, rate: '31.5%' },
]

function formatMoney(value: number | null | undefined, currency = 'CNY') {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  try {
    return new Intl.NumberFormat('zh-CN', { style: 'currency', currency, maximumFractionDigits: 2 }).format(value)
  }
  catch {
    return `${currency} ${value.toLocaleString('zh-CN')}`
  }
}

function formatRate(value: number | null | undefined) {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return `${value.toFixed(1)}%`
}

function formatDuration(ms: number | null | undefined) {
  if (ms === null || ms === undefined) return '暂无数据'
  if (ms < 1000) return `${ms} ms`
  return `${(ms / 1000).toFixed(1)} 秒`
}

function formatEfficiencyStatus(status: string, value: number | null, suffix = '') {
  if (value !== null && status === 'RECORDED') return `${value}${suffix}`
  if (value !== null && status === 'ESTIMATED') return `${value}${suffix}（估算）`
  if (status === 'NOT_CONFIGURED') return '待配置基准'
  return '暂无可靠数据'
}

function defaultDates() {
  const now = new Date()
  const start = new Date(now.getTime() - 29 * 86_400_000)
  const fmt = (date: Date) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
  return { startDate: fmt(start), endDate: fmt(now) }
}

function GuestAnalyticsView() {
  return (
    <section className="module-page">
      <DemoPageHeader
        source="DEMO"
        title="效果分析"
        description="量化经营转化、触达效率与 Agent 使用情况（游客模式展示演示数据）。"
        actions={<button className="button button-secondary" type="button" disabled title="登录后可导出真实分析报表"><DownloadSimple size={16} />导出报告</button>}
      />

      <div className="module-stat-grid analytics-stats" aria-label="效果指标">
        <div><span>演示节省时间</span><strong>46.8 小时</strong><small><ArrowUp size={11} />演示估算口径</small></div>
        <div><span>演示客户触达量</span><strong>286</strong><small>演示样例数据</small></div>
        <div><span>演示有效回复率</span><strong>31.5%</strong><small>演示样例数据</small></div>
        <div><span>演示投入产出比</span><strong>8.7x</strong><small>演示样例估算</small></div>
      </div>

      <div className="analytics-grid">
        <section className="surface chart-panel">
          <div className="panel-header"><div><h2>本周触达趋势（演示）</h2><p>按成功发送的客户动作统计</p></div><span className="chart-total">155 次</span></div>
          <div className="bar-chart" role="img" aria-label="本周每日客户触达数量柱状图">
            <div className="chart-y-labels"><span>40</span><span>30</span><span>20</span><span>10</span><span>0</span></div>
            <div className="chart-bars">
              {demoWeeklyActivity.map((day) => (
                <div className="chart-bar-item" key={day.label}>
                  <span className="bar-value">{day.contacts}</span>
                  <span className="chart-bar" style={{ height: `${day.value}%` }} />
                  <small>{day.label}</small>
                </div>
              ))}
            </div>
          </div>
        </section>

        <section className="surface funnel-panel">
          <div className="panel-header"><div><h2>动作转化漏斗（演示）</h2><p>过去 30 天演示数据</p></div><ChartLineUp size={18} /></div>
          <div className="funnel-list">
            {demoFunnel.map((stage, index) => (
              <div key={stage.label}>
                <span className="funnel-index">{index + 1}</span>
                <span><strong>{stage.label}</strong><small>{stage.rate} 阶段转化</small></span>
                <b>{stage.value}</b>
              </div>
            ))}
          </div>
        </section>
      </div>

      <section className="surface module-panel analytics-table-panel">
        <div className="module-toolbar"><div><h2>业务效果明细</h2><span>游客演示数据，登录真实组织后自动切换为实时统计</span></div></div>
        <p className="analytics-footnote"><ClockCounterClockwise size={13} />当前处于游客只读演示模式。</p>
      </section>
    </section>
  )
}

export function AnalyticsPage() {
  const isGuest = useIsGuest()
  if (isGuest) return <GuestAnalyticsView />
  return <LiveAnalyticsView />
}

function LiveAnalyticsView() {
  const queryClient = useQueryClient()
  const detailRef = useRef<HTMLElement | null>(null)
  const initialRange = useMemo(() => defaultDates(), [])
  const [preset, setPreset] = useState<AnalyticsRangePreset>('LAST_30_DAYS')
  const [customStart, setCustomStart] = useState(initialRange.startDate)
  const [customEnd, setCustomEnd] = useState(initialRange.endDate)
  const [ownerId, setOwnerId] = useState('')
  const [currency, setCurrency] = useState('CNY')
  const [trendMetric, setTrendMetric] = useState<'outreachSentCount' | 'validReplyCount' | 'agentRunCount'>('outreachSentCount')
  const [selectedStage, setSelectedStage] = useState<AnalyticsFunnelStageCode | null>(null)
  const [detailPage, setDetailPage] = useState(0)
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)

  const queryParams: AnalyticsQuery = useMemo(() => ({
    preset,
    startDate: preset === 'CUSTOM' ? customStart : undefined,
    endDate: preset === 'CUSTOM' ? customEnd : undefined,
    ownerId: ownerId || undefined,
    currency,
  }), [preset, customStart, customEnd, ownerId, currency])

  const validRange = preset !== 'CUSTOM' || (Boolean(customStart) && Boolean(customEnd) && customStart <= customEnd)

  const overviewQuery = useQuery({
    queryKey: ['analytics', 'overview', queryParams],
    queryFn: () => getAnalyticsOverview(queryParams),
    enabled: validRange,
  })
  const trendsQuery = useQuery({
    queryKey: ['analytics', 'trends', queryParams],
    queryFn: () => getAnalyticsTrends(queryParams),
    enabled: validRange,
  })
  const funnelQuery = useQuery({
    queryKey: ['analytics', 'funnel', queryParams],
    queryFn: () => getAnalyticsFunnel(queryParams),
    enabled: validRange,
  })
  const funnelDetailsQuery = useQuery({
    queryKey: ['analytics', 'funnel-details', queryParams, selectedStage ?? '', detailPage],
    queryFn: () => getAnalyticsFunnelDetails({
      ...queryParams,
      stage: selectedStage!,
      page: detailPage,
      size: 10,
    }),
    enabled: validRange && Boolean(selectedStage),
  })
  const usageQuery = useQuery({
    queryKey: ['analytics', 'agent-usage', queryParams],
    queryFn: () => getAnalyticsAgentUsage(queryParams),
    enabled: validRange,
  })
  const ownersQuery = useQuery({
    queryKey: ['customer-owners'],
    queryFn: getCustomerOwners,
  })

  async function handleExport(format: 'xlsx' | 'csv') {
    setExportError(null)
    setExporting(true)
    try {
      await exportAnalyticsReport(queryParams, format)
    }
    catch (error) {
      setExportError(error instanceof Error ? error.message : '导出效果分析失败')
    }
    finally {
      setExporting(false)
    }
  }

  function handleSelectFunnelStage(code: AnalyticsFunnelStageCode) {
    setSelectedStage(code)
    setDetailPage(0)
    detailRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }

  const overview = overviewQuery.data
  const trends = useMemo(() => trendsQuery.data ?? [], [trendsQuery.data])
  const funnel = funnelQuery.data
  const usage = usageQuery.data
  const activeCurrency = overview?.sales.currency ?? currency

  const maxTrendValue = useMemo(() => {
    const max = trends.reduce((acc, point) => Math.max(acc, point[trendMetric]), 0)
    // 纵轴最小顶刻度保持 2（刻度 2 / 1 / 0），避免最大值为 0 或 1 时中位刻度与顶刻度重复显示两个 1
    return max >= 2 ? max : 2
  }, [trends, trendMetric])

  const trendTotal = useMemo(
    () => trends.reduce((acc, point) => acc + point[trendMetric], 0),
    [trends, trendMetric],
  )

  const displayTrends = trends.length > 14 ? trends.slice(-14) : trends

  return (
    <section className="module-page">
      <DemoPageHeader
        source="LIVE"
        title="效果分析"
        description={overview
          ? `统计区间 ${overview.startDate} 至 ${overview.endDate}（${overview.timezone} · 赢单币种 ${activeCurrency}），所有经营、触达与 AI 指标来自真实业务记录。`
          : '基于真实业务记录量化销售经营、AI 执行、有效触达与模型成本。'}
        actions={(
          <div className="toolbar-controls">
            <button
              className="button button-secondary"
              type="button"
              onClick={() => void queryClient.invalidateQueries({ queryKey: ['analytics'] })}
              disabled={overviewQuery.isFetching}
            >
              <ArrowClockwise size={15} />刷新
            </button>
            <button
              className="button button-secondary"
              type="button"
              title="XLSX 包含效果总览、漏斗、每日趋势和模型用量 4 个工作表"
              disabled={exporting || !validRange}
              onClick={() => void handleExport('xlsx')}
            >
              <DownloadSimple size={16} />{exporting ? '导出中…' : '导出 Excel'}
            </button>
            <button
              className="button button-secondary"
              type="button"
              title="CSV 包含效果分析四维指标总览表"
              disabled={exporting || !validRange}
              onClick={() => void handleExport('csv')}
            >
              导出 CSV
            </button>
          </div>
        )}
      />

      <div className="surface forecast-filter-bar">
        <div className="segmented-filter period-filter" aria-label="分析时间范围">
          <CalendarBlank size={14} />
          {presets.map((item) => (
            <button
              key={item.value}
              type="button"
              className={preset === item.value ? 'is-active' : ''}
              onClick={() => { setPreset(item.value); setDetailPage(0) }}
            >
              {item.label}
            </button>
          ))}
        </div>

        {preset === 'CUSTOM' ? (
          <div className="forecast-date-range">
            <label>
              <span>开始日期</span>
              <input type="date" value={customStart} onChange={(e) => { setCustomStart(e.target.value); setDetailPage(0) }} />
            </label>
            <label>
              <span>结束日期</span>
              <input type="date" value={customEnd} onChange={(e) => { setCustomEnd(e.target.value); setDetailPage(0) }} />
            </label>
            {!validRange ? <small className="inline-error">结束日期不能早于开始日期</small> : null}
          </div>
        ) : null}

        {overview?.canViewAllOwners ? (
          <label className="forecast-inline-select">
            <span>销售负责人</span>
            <select aria-label="筛选销售负责人" value={ownerId} onChange={(e) => { setOwnerId(e.target.value); setDetailPage(0) }}>
              <option value="">全部团队成员</option>
              {(ownersQuery.data ?? []).map((member) => (
                <option key={member.id} value={member.id}>{member.name}</option>
              ))}
            </select>
          </label>
        ) : null}

        {(overview?.sales.availableCurrencies.length ?? 0) > 1 ? (
          <label className="forecast-inline-select">
            <span>赢单币种</span>
            <select aria-label="选择赢单币种" value={currency} onChange={(e) => setCurrency(e.target.value)}>
              {overview?.sales.availableCurrencies.map((item) => (
                <option key={item} value={item}>{item}</option>
              ))}
            </select>
          </label>
        ) : null}
      </div>

      {exportError ? (
        <div className="customer-query-state is-error">
          <WarningCircle size={18} />
          <strong>导出失败</strong>
          <span>{exportError}</span>
        </div>
      ) : null}

      {overviewQuery.isPending ? (
        <div className="surface customer-query-state">
          <SpinnerGap className="is-spinning" size={22} />
          <strong>正在聚合真实经营与 AI 分析数据</strong>
          <span>从销售、邮件与 Agent 执行记录实时计算…</span>
        </div>
      ) : overviewQuery.isError ? (
        <div className="surface customer-query-state is-error">
          <WarningCircle size={22} />
          <strong>效果分析加载失败</strong>
          <span>{overviewQuery.error.message}</span>
          <button className="compact-button is-primary" type="button" onClick={() => void overviewQuery.refetch()}>重试</button>
        </div>
      ) : overview ? (
        <>
          {overview.sales.excludedOtherCurrencyWonCount > 0 ? (
            <div className="forecast-notice-banner" role="status">
              <WarningCircle size={16} />
              <div>
                <strong>多币种隔离提示：</strong>
                当前已赢单金额仅统计 {activeCurrency}，另有 {overview.sales.excludedOtherCurrencyWonCount} 笔其他币种赢单未混算，可切换「赢单币种」查看。
              </div>
            </div>
          ) : null}

          <div className="module-stat-grid analytics-stats" aria-label="销售经营核心指标">
            <div>
              <span>已赢单金额（{activeCurrency}）</span>
              <strong>{formatMoney(overview.sales.wonAmount, activeCurrency)}</strong>
              <small>新增线索 {overview.sales.newLeadsCount} · 客户 {overview.sales.newCustomersCount} · 商机 {overview.sales.newOpportunitiesCount}</small>
            </div>
            <div>
              <span>签约与回款</span>
              <strong>{formatMoney(overview.sales.receivedAmount)}</strong>
              <small>签约 {formatMoney(overview.sales.signedContractAmount)} · 逾期 {formatMoney(overview.sales.overdueReceivableAmount)}</small>
            </div>
            <div>
              <span>成功触达与回复率</span>
              <strong>{overview.outreach.successfulOutreachCount} 次</strong>
              <small>获回复外发 {overview.outreach.repliedOutreachCount} 次（回复率 {formatRate(overview.outreach.replyRate)} · 总有效回信 {overview.outreach.validReplyCount} 封）</small>
            </div>
            <div>
              <span>Agent 执行与 Token</span>
              <strong>{overview.aiUsage.agentRunCount} 次</strong>
              <small>成功率 {formatRate(overview.aiUsage.agentSuccessRate)} · Token {overview.aiUsage.totalTokens.toLocaleString('zh-CN')}</small>
            </div>
          </div>

          <div className="analytics-grid">
            <section className="surface chart-panel">
              <div className="panel-header">
                <div>
                  <h2>每日活动趋势</h2>
                  <p>{trends.length > 14 ? '展示区间最近 14 天走势，完整明细可导出 Excel' : '按业务时区按日统计真实记录'}</p>
                </div>
                <div className="toolbar-controls">
                  <div className="segmented-filter" aria-label="趋势指标切换">
                    <button type="button" className={trendMetric === 'outreachSentCount' ? 'is-active' : ''} onClick={() => setTrendMetric('outreachSentCount')}>成功触达</button>
                    <button type="button" className={trendMetric === 'validReplyCount' ? 'is-active' : ''} onClick={() => setTrendMetric('validReplyCount')}>有效回复</button>
                    <button type="button" className={trendMetric === 'agentRunCount' ? 'is-active' : ''} onClick={() => setTrendMetric('agentRunCount')}>Agent 执行</button>
                  </div>
                  <span className="chart-total">{trendTotal} 次</span>
                </div>
              </div>
              {trendsQuery.isPending ? (
                <div className="customer-query-state"><SpinnerGap className="is-spinning" size={20} /><strong>加载趋势数据…</strong></div>
              ) : trendsQuery.isError ? (
                <div className="customer-query-state is-error"><WarningCircle size={20} /><span>{trendsQuery.error.message}</span></div>
              ) : displayTrends.length === 0 ? (
                <div className="filter-empty"><strong>当前区间暂无趋势数据</strong></div>
              ) : (
                <div className="bar-chart" role="img" aria-label="每日真实业务趋势柱状图">
                  <div className="chart-y-labels">
                    <span>{maxTrendValue}</span>
                    <span>{Math.round(maxTrendValue * 0.5)}</span>
                    <span>0</span>
                  </div>
                  <div className="chart-bars">
                    {displayTrends.map((day) => {
                      const val = day[trendMetric]
                      const pct = Math.max(val > 0 ? Math.round((val / maxTrendValue) * 100) : 0, val > 0 ? 4 : 0)
                      return (
                        <div className="chart-bar-item" key={day.date}>
                          <span className="bar-value">{val}</span>
                          <span className="chart-bar" style={{ height: `${pct}%` }} />
                          <small>{day.date.slice(5)}</small>
                        </div>
                      )
                    })}
                  </div>
                </div>
              )}
            </section>

            <section className="surface funnel-panel">
              <div className="panel-header">
                <div>
                  <h2>可追溯动作转化漏斗（点击查看关联明细）</h2>
                  <p>{funnel?.linkageRule ?? '严格按去重 (run_id, customer_id) 队列逐级关联'}</p>
                </div>
                <ChartLineUp size={18} />
              </div>
              {funnelQuery.isPending ? (
                <div className="customer-query-state"><SpinnerGap className="is-spinning" size={20} /><strong>加载漏斗数据…</strong></div>
              ) : funnelQuery.isError ? (
                <div className="customer-query-state is-error"><WarningCircle size={20} /><span>{funnelQuery.error.message}</span></div>
              ) : funnel ? (
                <>
                  <div className="funnel-list">
                    {funnel.stages.map((stage, index) => (
                      <button
                        key={stage.code}
                        type="button"
                        className={`funnel-stage-link ${selectedStage === stage.code ? 'is-selected' : ''}`}
                        onClick={() => handleSelectFunnelStage(stage.code as AnalyticsFunnelStageCode)}
                      >
                        <span className="funnel-index">{index + 1}</span>
                        <span style={{ textAlign: 'left' }}>
                          <strong>{stage.label}</strong>
                          <small>阶段转化 {formatRate(stage.stepConversionRate)} · {stage.description}</small>
                        </span>
                        <b>{stage.count}</b>
                      </button>
                    ))}
                  </div>
                  {funnel.excludedUnlinkedOutreachCount > 0 ? (
                    <p className="analytics-footnote">
                      另有 {funnel.excludedUnlinkedOutreachCount} 封手工/无动作关联外发邮件未纳入完整 Agent 漏斗。
                    </p>
                  ) : null}
                </>
              ) : null}
            </section>
          </div>

          {selectedStage ? (
            <section ref={detailRef} className="surface module-panel" aria-label="漏斗关联明细">
              <div className="module-toolbar">
                <div>
                  <h2>漏斗下钻明细：{funnelStageLabels[selectedStage] ?? selectedStage}</h2>
                  <span>
                    已保留当前时间范围（{overview.startDate} ~ {overview.endDate}）与负责人权限筛选
                    {funnelDetailsQuery.data ? ` · 共 ${funnelDetailsQuery.data.totalElements} 条关联记录` : ''}
                  </span>
                </div>
                <button className="compact-button" type="button" onClick={() => setSelectedStage(null)}>关闭明细</button>
              </div>
              {funnelDetailsQuery.isPending ? (
                <div className="customer-query-state"><SpinnerGap className="is-spinning" size={20} /><strong>正在加载关联明细…</strong></div>
              ) : funnelDetailsQuery.isError ? (
                <div className="customer-query-state is-error">
                  <WarningCircle size={20} />
                  <span>{funnelDetailsQuery.error.message}</span>
                  <button className="compact-button is-primary" type="button" onClick={() => void funnelDetailsQuery.refetch()}>重试</button>
                </div>
              ) : (funnelDetailsQuery.data?.content.length ?? 0) === 0 ? (
                <div className="filter-empty"><strong>当前阶段暂无关联记录</strong></div>
              ) : (
                <>
                  <div className="workspace-table-wrap">
                    <table className="workspace-table">
                      <thead>
                        <tr>
                          <th>客户</th>
                          <th>负责人</th>
                          <th>动作建议</th>
                          <th>审批状态</th>
                          <th>实际外发邮件</th>
                          <th>客户回复时间</th>
                        </tr>
                      </thead>
                      <tbody>
                        {funnelDetailsQuery.data!.content.map((item) => (
                          <tr key={`${item.runId}-${item.customerId}`}>
                            <td><strong>{item.customerName}</strong><br /><small className="muted-cell">Run {item.runId.slice(0, 8)}</small></td>
                            <td>{item.ownerName}</td>
                            <td>{item.actionType ?? '—'}</td>
                            <td>
                              {item.approvalStatus ?? '—'}
                              {item.approvedAt ? <><br /><small className="muted-cell">{new Date(item.approvedAt).toLocaleString('zh-CN')}</small></> : null}
                            </td>
                            <td>
                              {item.mailSubject ?? '—'}
                              {item.sentAt ? <><br /><small className="muted-cell">{new Date(item.sentAt).toLocaleString('zh-CN')}</small></> : null}
                            </td>
                            <td className="muted-cell">{item.repliedAt ? new Date(item.repliedAt).toLocaleString('zh-CN') : '—'}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                  {funnelDetailsQuery.data!.totalPages > 1 ? (
                    <footer className="table-pagination">
                      <span>第 {funnelDetailsQuery.data!.page + 1} / {funnelDetailsQuery.data!.totalPages} 页</span>
                      <div>
                        <button type="button" disabled={funnelDetailsQuery.data!.first} onClick={() => setDetailPage((p) => Math.max(0, p - 1))}>上一页</button>
                        <button type="button" disabled={funnelDetailsQuery.data!.last} onClick={() => setDetailPage((p) => p + 1)}>下一页</button>
                      </div>
                    </footer>
                  ) : null}
                </>
              )}
            </section>
          ) : null}

          <section className="surface module-panel analytics-table-panel">
            <div className="module-toolbar">
              <div>
                <h2>四维经营与效率明细</h2>
                <span>严格区分审批通过与实际发送，缺失成本或人工基准时不做估算编造</span>
              </div>
            </div>
            <div className="workspace-table-wrap">
              <table className="workspace-table">
                <thead>
                  <tr>
                    <th>指标分组</th>
                    <th>指标名称</th>
                    <th>当前数值</th>
                    <th>说明 / 口径</th>
                  </tr>
                </thead>
                <tbody>
                  <tr>
                    <td>销售经营</td>
                    <td>新增线索 / 客户 / 商机</td>
                    <td className="mono-value">{overview.sales.newLeadsCount} / {overview.sales.newCustomersCount} / {overview.sales.newOpportunitiesCount}</td>
                    <td>按创建时间统计组织内授权范围记录</td>
                  </tr>
                  <tr>
                    <td>销售经营</td>
                    <td>已输单数量</td>
                    <td className="mono-value">{overview.sales.lostCount}</td>
                    <td>按实际关闭时间统计</td>
                  </tr>
                  <tr>
                    <td>AI 使用</td>
                    <td>Agent 成功 / 失败 / 工具调用</td>
                    <td className="mono-value">{overview.aiUsage.agentSucceededCount} / {overview.aiUsage.agentFailedCount} / {overview.aiUsage.toolCallCount}</td>
                    <td>平均执行耗时：{formatDuration(overview.aiUsage.avgRunDurationMs)}</td>
                  </tr>
                  <tr>
                    <td>AI 使用</td>
                    <td>审批请求 / 通过 / 拒绝</td>
                    <td className="mono-value">{overview.aiUsage.approvalRequestedCount} / {overview.aiUsage.approvalApprovedCount} / {overview.aiUsage.approvalRejectedCount}</td>
                    <td>建议采纳率：{formatRate(overview.outreach.suggestionAdoptionRate)}</td>
                  </tr>
                  <tr>
                    <td>销售触达</td>
                    <td>跟进任务创建 / 完成</td>
                    <td className="mono-value">{overview.outreach.followUpCreatedCount} / {overview.outreach.followUpCompletedCount}</td>
                    <td>仅统计状态为 COMPLETED 的完成任务</td>
                  </tr>
                  <tr>
                    <td>销售触达</td>
                    <td>回复率归因口径</td>
                    <td className="mono-value">{formatRate(overview.outreach.replyRate)}</td>
                    <td>{overview.outreach.replyAttributionRule}</td>
                  </tr>
                  <tr>
                    <td>效率与成本</td>
                    <td>模型调用成本</td>
                    <td className="mono-value">
                      {overview.efficiency.costStatus === 'MULTI_CURRENCY' && overview.efficiency.costByCurrency.length > 0
                        ? overview.efficiency.costByCurrency.map((c) => `${c.amount.toFixed(4)} ${c.currency}`).join(' · ')
                        : (overview.efficiency.costStatus === 'MEASURED' || overview.efficiency.costStatus === 'RECORDED') && overview.efficiency.modelCostAmount !== null
                          ? formatMoney(overview.efficiency.modelCostAmount, overview.efficiency.costCurrency ?? 'USD')
                          : '暂无可靠数据'}
                    </td>
                    <td>
                      {overview.efficiency.costStatus === 'MULTI_CURRENCY'
                        ? '多币种分别统计，不直接相加'
                        : `单次执行成本：${overview.efficiency.avgCostPerAgentRun !== null ? formatMoney(overview.efficiency.avgCostPerAgentRun, overview.efficiency.costCurrency ?? 'USD') : '暂无可靠数据'} · 单次触达成本：${overview.efficiency.avgCostPerOutreach !== null ? formatMoney(overview.efficiency.avgCostPerOutreach, overview.efficiency.costCurrency ?? 'USD') : '暂无可靠数据'}`}
                    </td>
                  </tr>
                  <tr>
                    <td>效率与成本</td>
                    <td>节省工时 / Agent ROI</td>
                    <td className="mono-value">
                      {formatEfficiencyStatus(overview.efficiency.savedHoursStatus, overview.efficiency.savedHours, ' 小时')}
                      {' / '}
                      {formatEfficiencyStatus(overview.efficiency.roiStatus, overview.efficiency.roi, 'x')}
                    </td>
                    <td>{overview.efficiency.explanation}</td>
                  </tr>
                </tbody>
              </table>
            </div>

            {usage && usage.models.length > 0 ? (
              <div className="workspace-table-wrap" style={{ marginTop: 16 }}>
                <table className="workspace-table">
                  <thead>
                    <tr>
                      <th>模型供应商</th>
                      <th>模型名称</th>
                      <th>计费币种</th>
                      <th>成功调用次数</th>
                      <th>消耗 Token</th>
                      <th>平均延迟</th>
                      <th>记录成本</th>
                    </tr>
                  </thead>
                  <tbody>
                    {usage.models.map((item) => (
                      <tr key={`${item.provider}-${item.model}-${item.costCurrency ?? 'none'}`}>
                        <td>{item.provider}</td>
                        <td>{item.model}</td>
                        <td>{item.costCurrency ?? '—'}</td>
                        <td className="mono-value">{item.callCount}</td>
                        <td className="mono-value">{item.totalTokens.toLocaleString('zh-CN')}</td>
                        <td className="mono-value">{formatDuration(item.avgLatencyMs)}</td>
                        <td className="mono-value">{item.estimatedCost !== null ? item.estimatedCost.toFixed(4) : '未配置单价'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : null}

            <p className="analytics-footnote">
              <ClockCounterClockwise size={13} />最后更新时间：{new Date(overview.generatedAt).toLocaleString('zh-CN')}（实时聚合查询；导出 Excel 含 4 个工作表，导出 CSV 含总览指标表）。
            </p>
          </section>
        </>
      ) : null}
    </section>
  )
}
