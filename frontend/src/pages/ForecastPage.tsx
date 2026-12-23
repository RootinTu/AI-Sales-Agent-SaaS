import {
  ArrowClockwise,
  ArrowDown,
  ArrowUp,
  CalendarBlank,
  ChartLineUp,
  DownloadSimple,
  SlidersHorizontal,
  SpinnerGap,
  Target,
  WarningCircle,
  X,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useMemo, useRef, useState } from 'react'
import { getCustomerOwners } from '../api/customers-api'
import {
  exportForecastReport,
  getForecastOpportunities,
  getForecastOwners,
  getForecastSummary,
  getSalesTargets,
  upsertSalesTarget,
  type ForecastBucket,
  type ForecastPeriodType,
  type ForecastQuery,
  type SalesTarget,
  type SalesTargetUpsertInput,
} from '../api/forecast-api'
import { useIsGuest } from '../auth/use-auth'
import { DemoPageHeader } from '../components/layout/DemoPageHeader'
import { forecastCategoryLabels, mockOpportunities, salesTargets, type ForecastCategory } from '../data/mock-crm-data'
import { resolvePeriodKeyInTimeZone } from './forecast-period'

const periods: Array<{ value: ForecastPeriodType; label: string }> = [
  { value: 'MONTH', label: '本月' },
  { value: 'QUARTER', label: '本季度' },
  { value: 'YEAR', label: '本年度' },
  { value: 'CUSTOM', label: '自定义' },
]

const bucketLabels: Record<ForecastBucket, string> = {
  ALL: '全部计入预测商机',
  WON: '已赢单',
  COMMIT: '承诺预测',
  BEST_CASE: '最佳情况（含承诺）',
  PIPELINE: '普通管道',
  OPEN: '全部未关闭管道',
  LOST: '已输单（不计入预测）',
}

const stageLabels: Record<string, string> = {
  QUALIFIED: '需求确认',
  DISCOVERY: '需求调研',
  DEMO: '产品试用',
  PROPOSAL: '方案报价',
  NEGOTIATION: '商务谈判',
  WON: '已赢单',
  LOST: '已输单',
}

const targetSourceLabels: Record<string, string> = {
  TEAM: '企业团队目标',
  TEAM_CONFIGURED: '企业团队目标',
  OWNER: '个人销售目标',
  OWNER_CONFIGURED: '个人销售目标',
  SUM_OWNERS: '成员个人目标汇总',
  SUM_OF_OWNERS: '成员个人目标汇总',
  UNSET: '未设置目标',
  NONE: '未设置目标',
}

function formatMoney(value: number | null | undefined, currency = 'CNY') {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  try {
    return new Intl.NumberFormat('zh-CN', {
      style: 'currency',
      currency,
      maximumFractionDigits: 0,
    }).format(value)
  }
  catch {
    return `${currency} ${Math.round(value).toLocaleString('zh-CN')}`
  }
}

function formatRate(value: number | null | undefined) {
  if (value === null || value === undefined || Number.isNaN(value)) return '未设置目标'
  return `${value.toFixed(1)}%`
}

function defaultCustomDates() {
  const now = new Date()
  const start = new Date(now.getFullYear(), now.getMonth(), 1)
  const fmt = (date: Date) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
  return { startDate: fmt(start), endDate: fmt(now) }
}

function GuestForecastView() {
  const [period, setPeriod] = useState<'MONTH' | 'QUARTER' | 'YEAR'>('QUARTER')
  const periodFactor = period === 'MONTH' ? 0.42 : period === 'YEAR' ? 2.8 : 1
  const owners = Object.keys(salesTargets.owners) as Array<keyof typeof salesTargets.owners>
  const active = mockOpportunities.filter((item) => item.stage !== 'WON')
  const wonAmount = mockOpportunities.filter((item) => item.stage === 'WON').reduce((sum, item) => sum + item.amount, 0) * periodFactor
  const commitAmount = active.filter((item) => item.forecastCategory === 'COMMIT').reduce((sum, item) => sum + item.amount, 0) * periodFactor
  const bestCaseAmount = active.filter((item) => item.forecastCategory !== 'PIPELINE').reduce((sum, item) => sum + item.amount, 0) * periodFactor
  const weightedAmount = active.reduce((sum, item) => sum + item.amount * item.probability / 100, 0) * periodFactor
  const target = salesTargets.team * periodFactor
  const attainment = Math.round((wonAmount + commitAmount) / target * 100)

  const ownerRows = useMemo(() => owners.map((owner) => {
    const items = mockOpportunities.filter((item) => item.owner === owner)
    const closed = items.filter((item) => item.stage === 'WON').reduce((sum, item) => sum + item.amount, 0) * periodFactor
    const commit = items.filter((item) => item.stage !== 'WON' && item.forecastCategory === 'COMMIT').reduce((sum, item) => sum + item.amount, 0) * periodFactor
    const best = items.filter((item) => item.stage !== 'WON' && item.forecastCategory !== 'PIPELINE').reduce((sum, item) => sum + item.amount, 0) * periodFactor
    const ownerTarget = salesTargets.owners[owner] * periodFactor
    return { owner, target: ownerTarget, closed, commit, best, coverage: (items.filter((item) => item.stage !== 'WON').reduce((sum, item) => sum + item.amount, 0) * periodFactor) / ownerTarget }
  }), [owners, periodFactor])

  return (
    <section className="module-page crm-page forecast-page">
      <DemoPageHeader
        source="DEMO"
        title="销售预测"
        description="汇总目标、承诺金额和销售管道，提前识别收入缺口。"
        actions={(
          <div className="segmented-filter period-filter" aria-label="预测周期">
            <CalendarBlank size={14} />
            {(['MONTH', 'QUARTER', 'YEAR'] as const).map((item) => (
              <button className={period === item ? 'is-active' : ''} type="button" key={item} onClick={() => setPeriod(item)}>
                {item === 'MONTH' ? '本月' : item === 'QUARTER' ? '本季度' : '本年度'}
              </button>
            ))}
          </div>
        )}
      />

      <div className="forecast-summary surface">
        <section>
          <span>预测目标完成度</span>
          <strong>{attainment}%</strong>
          <div className="forecast-progress" aria-label={`目标完成度 ${attainment}%`}><i style={{ width: `${Math.min(attainment, 100)}%` }} /></div>
          <small>{formatMoney(wonAmount + commitAmount)} / {formatMoney(target)}（演示数据）</small>
        </section>
        <dl>
          <div><dt>已赢单</dt><dd>{formatMoney(wonAmount)}</dd><small><ArrowUp size={11} />计入实际收入</small></div>
          <div><dt>承诺预测</dt><dd>{formatMoney(commitAmount)}</dd><small>销售明确承诺</small></div>
          <div><dt>最佳情况</dt><dd>{formatMoney(bestCaseAmount)}</dd><small>包含承诺商机</small></div>
          <div><dt>加权管道</dt><dd>{formatMoney(weightedAmount)}</dd><small>按成交概率计算</small></div>
        </dl>
      </div>

      <div className="forecast-layout">
        <section className="surface module-panel forecast-table-panel">
          <div className="panel-header"><div><h2>团队预测</h2><p>按销售负责人汇总目标与预测金额（演示数据）</p></div><span className="count-label">{ownerRows.length} 人</span></div>
          <div className="workspace-table-wrap">
            <table className="workspace-table forecast-table">
              <thead><tr><th>销售</th><th>目标</th><th>已赢单</th><th>承诺</th><th>最佳情况</th><th>管道覆盖</th><th>风险</th></tr></thead>
              <tbody>
                {ownerRows.map((row) => {
                  const gap = row.target - row.closed - row.commit
                  return (
                    <tr key={row.owner}>
                      <td><span className="forecast-owner"><span>{row.owner.slice(0, 1)}</span><strong>{row.owner}</strong></span></td>
                      <td>{formatMoney(row.target)}</td>
                      <td>{formatMoney(row.closed)}</td>
                      <td>{formatMoney(row.commit)}</td>
                      <td>{formatMoney(row.best)}</td>
                      <td><span className="coverage-value">{row.coverage.toFixed(1)}x</span></td>
                      <td>{gap > 0 ? <span className="forecast-risk"><ArrowDown size={11} />缺口 {formatMoney(gap)}</span> : <span className="forecast-safe"><ArrowUp size={11} />目标可覆盖</span>}</td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        </section>

        <aside className="surface forecast-insights">
          <header><ChartLineUp size={18} /><div><h2>预测洞察</h2><p>游客演示管道概览</p></div></header>
          <div className="forecast-gap"><span>距目标仍差</span><strong>{formatMoney(Math.max(target - wonAmount - commitAmount, 0))}</strong><small>登录后可接入真实商机与销售目标</small></div>
          <section>
            <h3>优先推进</h3>
            {[...active].sort((a, b) => b.amount * b.probability - a.amount * a.probability).slice(0, 3).map((item) => (
              <article key={item.id}>
                <span><Target size={13} />{item.company}</span>
                <strong>{formatMoney(item.amount)}</strong>
                <small>{forecastCategoryLabels[item.forecastCategory as ForecastCategory]} · {item.probability}%</small>
              </article>
            ))}
          </section>
        </aside>
      </div>
    </section>
  )
}

export function ForecastPage() {
  const isGuest = useIsGuest()
  if (isGuest) return <GuestForecastView />
  return <LiveForecastView />
}

function LiveForecastView() {
  const queryClient = useQueryClient()
  const drilldownRef = useRef<HTMLElement | null>(null)
  const initialCustom = useMemo(() => defaultCustomDates(), [])

  const [periodType, setPeriodType] = useState<ForecastPeriodType>('QUARTER')
  const [customStart, setCustomStart] = useState(initialCustom.startDate)
  const [customEnd, setCustomEnd] = useState(initialCustom.endDate)
  const [ownerId, setOwnerId] = useState('')
  const [currency, setCurrency] = useState('CNY')
  const [bucket, setBucket] = useState<ForecastBucket>('ALL')
  const [drilldownOwnerId, setDrilldownOwnerId] = useState<string>('')
  const [page, setPage] = useState(0)

  const [targetModalOpen, setTargetModalOpen] = useState(false)
  const [targetModalOpenCount, setTargetModalOpenCount] = useState(0)
  const [targetScope, setTargetScope] = useState<'TEAM' | 'OWNER'>('TEAM')
  const [targetOwnerId, setTargetOwnerId] = useState('')
  const [editingTargetPeriod, setEditingTargetPeriod] = useState<{
    periodType: 'MONTH' | 'QUARTER' | 'YEAR'
    periodKey: string
    timeZone: string
    currency: string
    isCustomContext: boolean
    customStartDate?: string
    customEndDate?: string
  } | null>(null)
  const [acknowledgedRolloverKey, setAcknowledgedRolloverKey] = useState<string | null>(null)
  const [targetDraft, setTargetDraft] = useState<{
    key: string
    value: string
    baseId: string | null
    baseVersion: number | null
    baseAmount: string
  } | null>(null)
  const [pendingTargetAction, setPendingTargetAction] = useState<
    | { kind: 'scope'; nextScope: 'TEAM' | 'OWNER' }
    | { kind: 'owner'; nextOwnerId: string }
    | {
        kind: 'period'
        nextPeriod: {
          periodType: 'MONTH' | 'QUARTER' | 'YEAR'
          periodKey: string
          timeZone: string
          currency: string
          isCustomContext: boolean
          customStartDate?: string
          customEndDate?: string
        }
      }
    | { kind: 'close' }
    | null
  >(null)
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)

  const queryParams: ForecastQuery = useMemo(() => ({
    periodType,
    startDate: periodType === 'CUSTOM' ? customStart : undefined,
    endDate: periodType === 'CUSTOM' ? customEnd : undefined,
    ownerId: ownerId || undefined,
    currency,
  }), [periodType, customStart, customEnd, ownerId, currency])

  const validCustomRange = periodType !== 'CUSTOM' || (Boolean(customStart) && Boolean(customEnd) && customStart <= customEnd)

  const summaryQuery = useQuery({
    queryKey: ['forecast', 'summary', queryParams],
    queryFn: () => getForecastSummary(queryParams),
    enabled: validCustomRange,
  })

  const ownersQuery = useQuery({
    queryKey: ['forecast', 'owners', queryParams],
    queryFn: () => getForecastOwners(queryParams),
    enabled: validCustomRange,
  })

  const memberOptionsQuery = useQuery({
    queryKey: ['customer-owners'],
    queryFn: getCustomerOwners,
  })

  const effectiveDrilldownOwner = drilldownOwnerId || ownerId || undefined
  const opportunitiesQuery = useQuery({
    queryKey: ['forecast', 'opportunities', queryParams, effectiveDrilldownOwner ?? '', bucket, page],
    queryFn: () => getForecastOpportunities({
      ...queryParams,
      ownerId: effectiveDrilldownOwner,
      bucket,
      page,
      size: 10,
    }),
    enabled: validCustomRange,
  })

  const summary = summaryQuery.data
  const liveTargetPeriodType: 'MONTH' | 'QUARTER' | 'YEAR' = (
    summary?.targetPeriodType === 'MONTH'
    || summary?.targetPeriodType === 'QUARTER'
    || summary?.targetPeriodType === 'YEAR'
  )
    ? summary.targetPeriodType
    : (periodType === 'CUSTOM' ? 'QUARTER' : periodType)
  const liveTargetTimeZone = summary?.timezone || 'Asia/Shanghai'
  // 统一采用企业时区与服务端确定的实时目标周期
  const liveTargetPeriodKey = useMemo(() => {
    if (!summary) return ''
    if (summary.targetPeriodKey) return summary.targetPeriodKey
    if (periodType !== 'CUSTOM' && summary.periodKey) return summary.periodKey
    return resolvePeriodKeyInTimeZone(liveTargetPeriodType, summary.timezone, summary.generatedAt)
  }, [summary, periodType, liveTargetPeriodType])

  // 打开编辑弹窗时锁定本次编辑周期；后台刷新 summary 绝不自动替换当前正在编辑的业务周期
  const targetPeriodType: 'MONTH' | 'QUARTER' | 'YEAR' = editingTargetPeriod?.periodType ?? liveTargetPeriodType
  const targetTimeZone = editingTargetPeriod?.timeZone ?? liveTargetTimeZone
  const resolvedTargetPeriodKey = editingTargetPeriod?.periodKey ?? liveTargetPeriodKey
  const modalCurrency = editingTargetPeriod?.currency ?? (summary?.currency ?? currency)
  const modalCustomContext = editingTargetPeriod?.isCustomContext ?? (periodType === 'CUSTOM')
  const modalCustomStartDate = editingTargetPeriod?.customStartDate ?? summary?.startDate
  const modalCustomEndDate = editingTargetPeriod?.customEndDate ?? summary?.endDate

  const latestPeriodRolloverId = liveTargetPeriodKey ? `${liveTargetPeriodType}:${liveTargetPeriodKey}` : null
  const hasPeriodRolledOver = Boolean(
    targetModalOpen
    && editingTargetPeriod
    && liveTargetPeriodKey
    && (
      liveTargetPeriodType !== editingTargetPeriod.periodType
      || liveTargetPeriodKey !== editingTargetPeriod.periodKey
    ),
  )

  const targetsQuery = useQuery({
    queryKey: ['forecast', 'targets', targetPeriodType, resolvedTargetPeriodKey, modalCurrency, targetModalOpenCount],
    queryFn: () => getSalesTargets({
      periodType: targetPeriodType,
      periodKey: resolvedTargetPeriodKey,
      currency: modalCurrency,
    }),
    enabled: targetModalOpen && Boolean(summary?.canManageTargets) && Boolean(resolvedTargetPeriodKey),
    staleTime: 0,
  })

  const hasTargetSnapshot = targetsQuery.data !== undefined
  const targetLoading = targetsQuery.isPending && !hasTargetSnapshot
  const targetRefreshing = hasTargetSnapshot && targetsQuery.isFetching
  const matchedTarget = useMemo(
    () => findMatchingTarget(targetsQuery.data, targetScope, targetOwnerId, targetPeriodType, resolvedTargetPeriodKey),
    [targetsQuery.data, targetScope, targetOwnerId, targetPeriodType, resolvedTargetPeriodKey],
  )
  // 草稿身份仅绑定弹窗锁定的稳定业务键（范围/负责人/周期/币种），不随后台刷新或跨周期漂移失效
  const draftIdentityKey = targetModalOpen && Boolean(resolvedTargetPeriodKey)
    ? `${targetScope}:${targetScope === 'OWNER' ? targetOwnerId : 'TEAM'}:${targetPeriodType}:${resolvedTargetPeriodKey}:${modalCurrency}`
    : null
  const serverId = matchedTarget?.id ?? null
  const serverVersion = matchedTarget?.version ?? null
  const serverAmountSnapshot = hasTargetSnapshot ? (matchedTarget ? String(matchedTarget.targetAmount) : '') : ''
  const hasActiveDraft = Boolean(draftIdentityKey) && targetDraft?.key === draftIdentityKey
  const isServerVersionChanged = Boolean(hasActiveDraft && hasTargetSnapshot && !targetsQuery.isError && (
    targetDraft.baseId !== serverId
    || targetDraft.baseVersion !== serverVersion
    || targetDraft.baseAmount !== serverAmountSnapshot
  ))
  const targetAmountInput = hasActiveDraft
    ? targetDraft.value
    : serverAmountSnapshot

  const isTargetDirty = hasActiveDraft && (
    targetDraft.value.trim() !== targetDraft.baseAmount
    || isServerVersionChanged
  )

  const saveTargetMutation = useMutation({
    mutationFn: (input: SalesTargetUpsertInput) => upsertSalesTarget(input),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['forecast'] })
      setTargetModalOpen(false)
      setEditingTargetPeriod(null)
      setAcknowledgedRolloverKey(null)
      setTargetDraft(null)
      setPendingTargetAction(null)
    },
  })

  async function handleExport(format: 'xlsx' | 'csv', mode: 'full' | 'filtered') {
    setExportError(null)
    setExporting(true)
    try {
      const exportQuery: ForecastQuery & { bucket?: ForecastBucket } = mode === 'filtered'
        ? {
            ...queryParams,
            ownerId: effectiveDrilldownOwner,
            bucket,
          }
        : {
            ...queryParams,
            bucket: 'ALL',
          }
      await exportForecastReport(exportQuery, format)
    }
    catch (error) {
      setExportError(error instanceof Error ? error.message : '导出销售预测失败')
    }
    finally {
      setExporting(false)
    }
  }

  function handleDrilldown(nextBucket: ForecastBucket, nextOwnerId = '') {
    setBucket(nextBucket)
    setDrilldownOwnerId(nextOwnerId)
    setPage(0)
    if (drilldownRef.current && typeof drilldownRef.current.scrollIntoView === 'function') {
      drilldownRef.current.scrollIntoView({ behavior: 'smooth', block: 'start' })
    }
  }

  function buildCurrentEditingPeriod() {
    return {
      periodType: liveTargetPeriodType,
      periodKey: liveTargetPeriodKey,
      timeZone: liveTargetTimeZone,
      currency: summary?.currency ?? currency,
      isCustomContext: periodType === 'CUSTOM',
      customStartDate: periodType === 'CUSTOM' ? summary?.startDate : undefined,
      customEndDate: periodType === 'CUSTOM' ? summary?.endDate : undefined,
    }
  }

  function openTargetModal() {
    if (!liveTargetPeriodKey) return
    saveTargetMutation.reset()
    setTargetScope(ownerId ? 'OWNER' : 'TEAM')
    setTargetOwnerId(ownerId || (memberOptionsQuery.data?.[0]?.id ?? ''))
    setEditingTargetPeriod(buildCurrentEditingPeriod())
    setAcknowledgedRolloverKey(null)
    setTargetDraft(null)
    setPendingTargetAction(null)
    setTargetModalOpenCount((c) => c + 1)
    setTargetModalOpen(true)
  }

  function applyPendingTargetAction(action: NonNullable<typeof pendingTargetAction>) {
    saveTargetMutation.reset()
    setPendingTargetAction(null)
    setTargetDraft(null)
    if (action.kind === 'close') {
      setTargetModalOpen(false)
      setEditingTargetPeriod(null)
      setAcknowledgedRolloverKey(null)
      return
    }
    if (action.kind === 'period') {
      setEditingTargetPeriod(action.nextPeriod)
      setAcknowledgedRolloverKey(null)
      return
    }
    if (action.kind === 'scope') {
      setTargetScope(action.nextScope)
      if (action.nextScope === 'OWNER' && !targetOwnerId) {
        setTargetOwnerId(memberOptionsQuery.data?.[0]?.id ?? '')
      }
      return
    }
    setTargetOwnerId(action.nextOwnerId)
  }

  function handleTargetScopeChange(nextScope: 'TEAM' | 'OWNER') {
    if (nextScope === targetScope) return
    if (isTargetDirty) {
      setPendingTargetAction({ kind: 'scope', nextScope })
      return
    }
    applyPendingTargetAction({ kind: 'scope', nextScope })
  }

  function handleTargetOwnerChange(nextOwnerId: string) {
    if (nextOwnerId === targetOwnerId) return
    if (isTargetDirty) {
      setPendingTargetAction({ kind: 'owner', nextOwnerId })
      return
    }
    applyPendingTargetAction({ kind: 'owner', nextOwnerId })
  }

  function handleSwitchToLatestPeriod() {
    if (!liveTargetPeriodKey) return
    const nextPeriod = buildCurrentEditingPeriod()
    if (
      editingTargetPeriod
      && editingTargetPeriod.periodType === nextPeriod.periodType
      && editingTargetPeriod.periodKey === nextPeriod.periodKey
    ) {
      return
    }
    if (isTargetDirty) {
      setPendingTargetAction({ kind: 'period', nextPeriod })
      return
    }
    applyPendingTargetAction({ kind: 'period', nextPeriod })
  }

  function requestCloseTargetModal() {
    if (isTargetDirty) {
      setPendingTargetAction({ kind: 'close' })
      return
    }
    applyPendingTargetAction({ kind: 'close' })
  }

  function handleRefreshTargets() {
    // 手动刷新仅重新拉取服务端状态，绝不预先清除本地未保存草稿及编辑基准
    saveTargetMutation.reset()
    setPendingTargetAction(null)
    void targetsQuery.refetch()
  }

  function handleAcceptServerTarget() {
    saveTargetMutation.reset()
    setPendingTargetAction(null)
    setTargetDraft(null)
  }

  function handleRebaseDraftToServer() {
    if (!hasActiveDraft || !hasTargetSnapshot || targetsQuery.isError || !draftIdentityKey) return
    saveTargetMutation.reset()
    setTargetDraft({
      key: draftIdentityKey,
      value: targetDraft.value,
      baseId: serverId,
      baseVersion: serverVersion,
      baseAmount: serverAmountSnapshot,
    })
  }

  function submitTarget(event: React.FormEvent) {
    event.preventDefault()
    if (
      !hasTargetSnapshot
      || !resolvedTargetPeriodKey
      || targetsQuery.isFetching
      || targetsQuery.isError
      || isServerVersionChanged
      || saveTargetMutation.isPending
    ) {
      return
    }
    if (targetScope === 'OWNER' && !targetOwnerId) return
    const amount = Number(targetAmountInput)
    if (!Number.isFinite(amount) || amount <= 0) return
    const submitVersion = hasActiveDraft ? targetDraft.baseVersion : (matchedTarget?.version ?? null)
    saveTargetMutation.mutate({
      scopeType: targetScope,
      ownerMemberId: targetScope === 'OWNER' ? targetOwnerId : null,
      periodType: targetPeriodType,
      periodKey: resolvedTargetPeriodKey,
      targetAmount: amount,
      currency: modalCurrency,
      version: submitVersion,
    })
  }

  const activeCurrency = summary?.currency ?? currency
  const ownerRows = ownersQuery.data ?? []
  const opportunities = opportunitiesQuery.data?.content ?? []

  return (
    <section className="module-page crm-page forecast-page">
      <DemoPageHeader
        source="LIVE"
        title="销售预测"
        description={summary
          ? `统计区间 ${summary.startDate} 至 ${summary.endDate}（${summary.timezone} · ${activeCurrency}），来自真实商机与销售目标。`
          : '基于真实商机与销售目标汇总赢单、承诺预测和加权管道。'}
        actions={(
          <div className="toolbar-controls forecast-header-actions">
            <div className="segmented-filter period-filter" aria-label="预测周期">
              <CalendarBlank size={14} />
              {periods.map((item) => (
                <button
                  className={periodType === item.value ? 'is-active' : ''}
                  type="button"
                  key={item.value}
                  onClick={() => { setPeriodType(item.value); setPage(0) }}
                >
                  {item.label}
                </button>
              ))}
            </div>
            <button
              className="button button-secondary"
              type="button"
              onClick={() => void queryClient.invalidateQueries({ queryKey: ['forecast'] })}
              disabled={summaryQuery.isFetching}
            >
              <ArrowClockwise size={15} />刷新
            </button>
            <button
              className="button button-secondary"
              type="button"
              disabled={exporting || !validCustomRange}
              onClick={() => void handleExport('xlsx', 'full')}
            >
              <DownloadSimple size={15} />{exporting ? '导出中…' : '导出完整预测报表'}
            </button>
            {summary?.canManageTargets ? (
              <button className="button button-primary" type="button" onClick={openTargetModal}>
                <SlidersHorizontal size={15} />设置目标
              </button>
            ) : null}
          </div>
        )}
      />

      <div className="surface forecast-filter-bar">
        {periodType === 'CUSTOM' ? (
          <div className="forecast-date-range">
            <label>
              <span>开始日期</span>
              <input type="date" value={customStart} onChange={(e) => { setCustomStart(e.target.value); setPage(0) }} />
            </label>
            <label>
              <span>结束日期</span>
              <input type="date" value={customEnd} onChange={(e) => { setCustomEnd(e.target.value); setPage(0) }} />
            </label>
            {!validCustomRange ? <small className="inline-error">结束日期不能早于开始日期</small> : null}
          </div>
        ) : null}

        {summary?.canViewAllOwners ? (
          <label className="forecast-inline-select">
            <span>销售负责人</span>
            <select
              aria-label="筛选销售负责人"
              value={ownerId}
              onChange={(e) => { setOwnerId(e.target.value); setDrilldownOwnerId(''); setPage(0) }}
            >
              <option value="">全部团队成员</option>
              {(memberOptionsQuery.data ?? []).map((member) => (
                <option key={member.id} value={member.id}>{member.name}</option>
              ))}
            </select>
          </label>
        ) : null}

        {(summary?.availableCurrencies.length ?? 0) > 1 ? (
          <label className="forecast-inline-select">
            <span>统计币种</span>
            <select aria-label="选择统计币种" value={currency} onChange={(e) => { setCurrency(e.target.value); setPage(0) }}>
              {summary?.availableCurrencies.map((item) => (
                <option key={item} value={item}>{item}</option>
              ))}
            </select>
          </label>
        ) : null}

        <div className="forecast-filter-meta">
          {summary ? (
            <>
              <span>目标口径：{targetSourceLabels[summary.targetSource] ?? summary.targetSource}</span>
              <span>更新于 {new Date(summary.generatedAt).toLocaleString('zh-CN')}</span>
            </>
          ) : null}
          <button
            className="text-action-link"
            type="button"
            disabled={exporting || !validCustomRange}
            onClick={() => void handleExport('csv', 'full')}
          >
            导出完整 CSV
          </button>
        </div>
      </div>

      {exportError ? (
        <div className="customer-query-state is-error">
          <WarningCircle size={18} />
          <strong>导出失败</strong>
          <span>{exportError}</span>
        </div>
      ) : null}

      {summaryQuery.isPending ? (
        <div className="surface customer-query-state">
          <SpinnerGap className="is-spinning" size={22} />
          <strong>正在聚合真实销售预测</strong>
          <span>正在从商机与目标表计算指标…</span>
        </div>
      ) : summaryQuery.isError ? (
        <div className="surface customer-query-state is-error">
          <WarningCircle size={22} />
          <strong>销售预测加载失败</strong>
          <span>{summaryQuery.error.message}</span>
          <button className="compact-button is-primary" type="button" onClick={() => void summaryQuery.refetch()}>重试</button>
        </div>
      ) : summary ? (
        <>
          {(summary.missingCloseDateOpenCount > 0 || summary.missingWonDateCount > 0 || summary.missingCurrencyCount > 0 || summary.excludedOtherCurrencyCount > 0) ? (
            <div className="forecast-notice-banner" role="status">
              <WarningCircle size={16} />
              <div>
                <strong>统计缺口与币种提示：</strong>
                {summary.missingCloseDateOpenCount > 0 ? <span>有 {summary.missingCloseDateOpenCount} 笔未关闭商机缺少预计成交日期，未计入本周期管道；</span> : null}
                {summary.missingWonDateCount > 0 ? <span>有 {summary.missingWonDateCount} 笔已赢单商机缺少成交日期记录，未计入周期赢单；</span> : null}
                {summary.missingCurrencyCount > 0 ? <span>有 {summary.missingCurrencyCount} 笔商机未填币种（默认按 CNY 归类）；</span> : null}
                {summary.excludedOtherCurrencyCount > 0 ? <span>另有 {summary.excludedOtherCurrencyCount} 笔其他币种商机未混入 {activeCurrency} 汇总，可切换币种查看。</span> : null}
              </div>
            </div>
          ) : null}

          <div className="forecast-summary surface">
            <section>
              <span>预测目标完成率（赢单 + 承诺）</span>
              <strong>{formatRate(summary.forecastAttainmentRate)}</strong>
              <div className="forecast-progress" aria-label={`预测目标完成率 ${formatRate(summary.forecastAttainmentRate)}`}>
                <i style={{ width: `${Math.min(Math.max(summary.forecastAttainmentRate ?? 0, 0), 100)}%` }} />
              </div>
              <small>
                实际完成率：{formatRate(summary.actualAttainmentRate)} · 目标：{summary.targetAmount != null ? formatMoney(summary.targetAmount, activeCurrency) : '未设置目标'}
              </small>
            </section>
            <dl>
              <div>
                <dt>已赢单</dt>
                <dd>
                  <button className="metric-drilldown-button" type="button" onClick={() => handleDrilldown('WON')}>
                    {formatMoney(summary.wonAmount, activeCurrency)}
                  </button>
                </dd>
                <small><ArrowUp size={11} />按成交时间计入实际收入</small>
              </div>
              <div>
                <dt>承诺预测</dt>
                <dd>
                  <button className="metric-drilldown-button" type="button" onClick={() => handleDrilldown('COMMIT')}>
                    {formatMoney(summary.commitAmount, activeCurrency)}
                  </button>
                </dd>
                <small>未关闭且分类为 COMMIT</small>
              </div>
              <div>
                <dt>最佳情况</dt>
                <dd>
                  <button className="metric-drilldown-button" type="button" onClick={() => handleDrilldown('BEST_CASE')}>
                    {formatMoney(summary.bestCaseAmount, activeCurrency)}
                  </button>
                </dd>
                <small>含 COMMIT 与 BEST_CASE</small>
              </div>
              <div>
                <dt>加权销售管道</dt>
                <dd>
                  <button className="metric-drilldown-button" type="button" onClick={() => handleDrilldown('OPEN')}>
                    {formatMoney(summary.weightedPipelineAmount, activeCurrency)}
                  </button>
                </dd>
                <small>未关闭商机 SUM(金额 × 概率%)</small>
              </div>
            </dl>
          </div>

          <div className="forecast-layout">
            <section className="surface module-panel forecast-table-panel">
              <div className="panel-header">
                <div>
                  <h2>团队预测</h2>
                  <p>按销售负责人汇总目标、已赢单、承诺与管道覆盖（点击负责人可核对明细）</p>
                </div>
                <span className="count-label">{ownerRows.length} 人</span>
              </div>
              {ownersQuery.isPending ? (
                <div className="customer-query-state"><SpinnerGap className="is-spinning" size={20} /><strong>加载成员统计…</strong></div>
              ) : ownersQuery.isError ? (
                <div className="customer-query-state is-error">
                  <WarningCircle size={20} />
                  <strong>成员统计加载失败</strong>
                  <span>{ownersQuery.error.message}</span>
                  <button className="compact-button is-primary" type="button" onClick={() => void ownersQuery.refetch()}>重试</button>
                </div>
              ) : ownerRows.length === 0 ? (
                <div className="filter-empty">
                  <Target size={22} />
                  <strong>当前周期暂无可统计商机</strong>
                  <span>在商机管理中补充预计成交日期或推进商机阶段后，数据会自动计入预测。</span>
                </div>
              ) : (
                <div className="workspace-table-wrap">
                  <table className="workspace-table forecast-table">
                    <thead>
                      <tr>
                        <th>销售</th>
                        <th>销售目标</th>
                        <th>已赢单</th>
                        <th>承诺</th>
                        <th>最佳情况</th>
                        <th>加权管道</th>
                        <th>管道覆盖</th>
                        <th>风险 / 缺口</th>
                      </tr>
                    </thead>
                    <tbody>
                      {ownerRows.map((row) => (
                        <tr key={row.ownerMemberId ?? row.ownerName}>
                          <td>
                            <button
                              className="customer-link forecast-owner"
                              type="button"
                              onClick={() => handleDrilldown('ALL', row.ownerMemberId ?? '')}
                            >
                              <span>{row.ownerName.slice(0, 1)}</span>
                              <strong>{row.ownerName}</strong>
                            </button>
                          </td>
                          <td>{row.targetConfigured ? formatMoney(row.targetAmount, activeCurrency) : '未设置'}</td>
                          <td>{formatMoney(row.wonAmount, activeCurrency)}</td>
                          <td>{formatMoney(row.commitAmount, activeCurrency)}</td>
                          <td>{formatMoney(row.bestCaseAmount, activeCurrency)}</td>
                          <td>{formatMoney(row.weightedPipelineAmount, activeCurrency)}</td>
                          <td><span className="coverage-value">{row.pipelineCoverageRatio != null ? `${row.pipelineCoverageRatio.toFixed(2)}x` : '—'}</span></td>
                          <td>
                            {!row.targetConfigured ? (
                              <span className="muted-cell">未设置目标</span>
                            ) : (row.forecastGap ?? 0) > 0 ? (
                              <span className="forecast-risk"><ArrowDown size={11} />缺口 {formatMoney(row.forecastGap, activeCurrency)}</span>
                            ) : (
                              <span className="forecast-safe"><ArrowUp size={11} />目标可覆盖</span>
                            )}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </section>

            <aside className="surface forecast-insights">
              <header><ChartLineUp size={18} /><div><h2>目标缺口与口径</h2><p>实时核算，无静态倍率</p></div></header>
              <div className="forecast-gap">
                <span>剩余实际目标缺口（目标 − 已赢单）</span>
                <strong>{summary.remainingTargetGap != null ? formatMoney(summary.remainingTargetGap, activeCurrency) : '未设置目标'}</strong>
                <small>
                  预测缺口：{summary.forecastGap != null ? formatMoney(summary.forecastGap, activeCurrency) : '未设置目标'}
                </small>
              </div>
              <div className="forecast-gap">
                <span>管道覆盖率</span>
                <strong>{summary.pipelineCoverageRatio != null ? `${summary.pipelineCoverageRatio.toFixed(2)}x` : '—'}</strong>
                <small>{summary.pipelineCoverageFormula}</small>
              </div>
              <div className="forecast-gap">
                <span>本周期已输单金额（不计入预测）</span>
                <strong>
                  <button className="metric-drilldown-button" type="button" onClick={() => handleDrilldown('LOST')}>
                    {formatMoney(summary.lostAmount, activeCurrency)}
                  </button>
                </strong>
                <small>仅作复盘参考，不参与管道与预测统计</small>
              </div>
            </aside>
          </div>

          <section ref={drilldownRef} className="surface module-panel">
            <div className="module-toolbar">
              <div>
                <h2>计入预测的商机明细</h2>
                <span>
                  当前视图：{bucketLabels[bucket]}
                  {opportunitiesQuery.data ? ` · 共 ${opportunitiesQuery.data.totalElements} 笔` : ''}
                  {drilldownOwnerId ? '（已按选中负责人筛选）' : ''}
                </span>
              </div>
              <div className="toolbar-controls">
                <div className="segmented-filter" role="tablist" aria-label="商机明细分类">
                  {(['ALL', 'WON', 'COMMIT', 'BEST_CASE', 'PIPELINE', 'LOST'] as ForecastBucket[]).map((item) => (
                    <button
                      key={item}
                      type="button"
                      className={bucket === item ? 'is-active' : ''}
                      onClick={() => { setBucket(item); setPage(0) }}
                    >
                      {item === 'ALL' ? '全部' : item === 'WON' ? '已赢单' : item === 'COMMIT' ? '承诺' : item === 'BEST_CASE' ? '最佳情况' : item === 'PIPELINE' ? '管道' : '已输单'}
                    </button>
                  ))}
                </div>
                {drilldownOwnerId ? (
                  <button className="compact-button" type="button" onClick={() => { setDrilldownOwnerId(''); setPage(0) }}>
                    清除负责人筛选
                  </button>
                ) : null}
                <button
                  className="compact-button"
                  type="button"
                  disabled={exporting || !validCustomRange}
                  onClick={() => void handleExport('xlsx', 'filtered')}
                >
                  <DownloadSimple size={14} />导出当前筛选明细
                </button>
                <button
                  className="text-action-link"
                  type="button"
                  disabled={exporting || !validCustomRange}
                  onClick={() => void handleExport('csv', 'filtered')}
                >
                  当前筛选 CSV
                </button>
              </div>
            </div>

            {opportunitiesQuery.isPending ? (
              <div className="customer-query-state"><SpinnerGap className="is-spinning" size={20} /><strong>加载商机明细…</strong></div>
            ) : opportunitiesQuery.isError ? (
              <div className="customer-query-state is-error">
                <WarningCircle size={20} />
                <strong>商机明细加载失败</strong>
                <span>{opportunitiesQuery.error.message}</span>
                <button className="compact-button is-primary" type="button" onClick={() => void opportunitiesQuery.refetch()}>重试</button>
              </div>
            ) : opportunities.length === 0 ? (
              <div className="filter-empty">
                <Target size={20} />
                <strong>该分类下暂无商机</strong>
                <span>切换周期或商机分类以核对其他记录。</span>
              </div>
            ) : (
              <>
                <div className="workspace-table-wrap">
                  <table className="workspace-table">
                    <thead>
                      <tr>
                        <th>客户 / 商机</th>
                        <th>负责人</th>
                        <th>阶段</th>
                        <th>预测分类</th>
                        <th>金额</th>
                        <th>成交概率</th>
                        <th>加权金额</th>
                        <th>预计/实际成交日期</th>
                      </tr>
                    </thead>
                    <tbody>
                      {opportunities.map((item) => (
                        <tr key={item.id}>
                          <td><strong>{item.company}</strong><br /><small className="muted-cell">{item.name}</small></td>
                          <td>{item.ownerName}</td>
                          <td><span className="stage-label">{stageLabels[item.stage] ?? item.stage}</span></td>
                          <td>{forecastCategoryLabels[item.forecastCategory as ForecastCategory] ?? item.forecastCategory}</td>
                          <td className="mono-value">{formatMoney(item.amount, item.currency)}</td>
                          <td className="mono-value">{item.probability}%</td>
                          <td className="mono-value">{formatMoney(item.weightedAmount, item.currency)}</td>
                          <td className="muted-cell">
                            {item.status === 'WON' || item.status === 'LOST'
                              ? (item.closedAt ? new Date(item.closedAt).toLocaleDateString('zh-CN') : '—')
                              : (item.expectedCloseDate ?? '—')}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
                {opportunitiesQuery.data && opportunitiesQuery.data.totalPages > 1 ? (
                  <footer className="table-pagination">
                    <span>第 {opportunitiesQuery.data.page + 1} / {opportunitiesQuery.data.totalPages} 页</span>
                    <div>
                      <button type="button" disabled={opportunitiesQuery.data.first} onClick={() => setPage((p) => Math.max(0, p - 1))}>上一页</button>
                      <button type="button" disabled={opportunitiesQuery.data.last} onClick={() => setPage((p) => p + 1)}>下一页</button>
                    </div>
                  </footer>
                ) : null}
              </>
            )}
          </section>
        </>
      ) : null}

      {targetModalOpen ? (
        <div className="drawer-backdrop" role="dialog" aria-modal="true" aria-label="设置销售目标">
          <div className="surface modal-card">
            <header className="modal-card-header">
              <div>
                <h2>设置销售目标</h2>
                <p>
                  {modalCustomContext
                    ? `标准目标周期：${resolvedTargetPeriodKey}（${targetPeriodLabel(targetPeriodType)} · ${targetTimeZone}） · 币种：${modalCurrency}`
                    : `周期：${resolvedTargetPeriodKey}（${targetTimeZone}） · 币种：${modalCurrency}`}
                </p>
              </div>
              <button className="icon-button" type="button" aria-label="关闭" onClick={requestCloseTargetModal}>
                <X size={18} />
              </button>
            </header>
            <form className="modal-form" onSubmit={submitTarget}>
              <label>
                <span>目标范围</span>
                <select
                  aria-label="目标范围"
                  value={targetScope}
                  disabled={targetLoading || saveTargetMutation.isPending}
                  onChange={(e) => handleTargetScopeChange(e.target.value as 'TEAM' | 'OWNER')}
                >
                  <option value="TEAM">企业团队目标（不与个人目标叠加）</option>
                  <option value="OWNER">个人销售目标</option>
                </select>
              </label>

              {targetScope === 'OWNER' ? (
                <label>
                  <span>销售负责人</span>
                  <select
                    aria-label="目标销售负责人"
                    value={targetOwnerId}
                    disabled={targetLoading || saveTargetMutation.isPending}
                    onChange={(e) => handleTargetOwnerChange(e.target.value)}
                    required
                  >
                    <option value="">请选择负责人</option>
                    {(memberOptionsQuery.data ?? []).map((member) => (
                      <option key={member.id} value={member.id}>{member.name}</option>
                    ))}
                  </select>
                </label>
              ) : null}

              {modalCustomContext && modalCustomStartDate && modalCustomEndDate ? (
                <p className="muted-cell" role="note">
                  自定义日期区间（{modalCustomStartDate} 至 {modalCustomEndDate}）不单独配置销售目标，当前实际配置的是企业时区（{targetTimeZone}）对应的标准{targetPeriodLabel(targetPeriodType)}目标：{resolvedTargetPeriodKey}。
                </p>
              ) : null}

              {hasPeriodRolledOver && editingTargetPeriod ? (
                acknowledgedRolloverKey === latestPeriodRolloverId ? (
                  <p className="muted-cell" role="status">
                    企业当前周期已更新为 {liveTargetPeriodKey}；当前仍固定编辑原周期 {editingTargetPeriod.periodKey}。{' '}
                    <button className="text-action-link" type="button" onClick={handleSwitchToLatestPeriod}>
                      切换至新周期 {liveTargetPeriodKey}
                    </button>
                  </p>
                ) : (
                  <div className="forecast-notice-banner" role="alert">
                    <WarningCircle size={16} />
                    <div>
                      <strong>企业当前周期已切换至 {liveTargetPeriodKey}</strong>
                      <span>
                        当前弹窗仍固定编辑原周期 {editingTargetPeriod.periodKey}（{targetPeriodLabel(editingTargetPeriod.periodType)} · {editingTargetPeriod.timeZone}），未自动替换，避免丢失未保存草稿或将旧周期金额误提交至新周期。
                      </span>
                      <div className="toolbar-controls" style={{ marginTop: 8 }}>
                        <button
                          className="compact-button"
                          type="button"
                          onClick={() => setAcknowledgedRolloverKey(latestPeriodRolloverId)}
                        >
                          继续编辑原周期 {editingTargetPeriod.periodKey}
                        </button>
                        <button
                          className="compact-button is-primary"
                          type="button"
                          onClick={handleSwitchToLatestPeriod}
                        >
                          切换至新周期 {liveTargetPeriodKey}
                        </button>
                      </div>
                    </div>
                  </div>
                )
              ) : null}

              {targetLoading ? (
                <p className="muted-cell" role="status">正在加载最新目标与版本信息…</p>
              ) : targetRefreshing ? (
                <p className="muted-cell" role="status">正在后台同步最新目标…</p>
              ) : null}

              {targetsQuery.isError ? (
                <div className="customer-query-state is-error" role="alert">
                  <WarningCircle size={16} />
                  <strong>目标数据加载失败，暂不可保存</strong>
                  <span>
                    {targetsQuery.error instanceof Error ? targetsQuery.error.message : '请重试'}
                    {hasActiveDraft ? '（当前未保存草稿已保留）' : ''}
                  </span>
                  <button className="compact-button is-primary" type="button" onClick={handleRefreshTargets}>
                    重试加载
                  </button>
                </div>
              ) : null}

              {isServerVersionChanged && targetDraft ? (
                <div className="forecast-notice-banner" role="alert">
                  <WarningCircle size={16} />
                  <div>
                    <strong>服务器目标已更新，存在版本冲突</strong>
                    <span>
                      已保留你的草稿 {targetDraft.value ? formatMoney(Number(targetDraft.value), activeCurrency) : '（空）'}
                      （编辑基准：{targetDraft.baseVersion != null ? `v${targetDraft.baseVersion} · ${formatMoney(Number(targetDraft.baseAmount), activeCurrency)}` : '未设置'}）。
                      服务器最新：{matchedTarget ? `v${matchedTarget.version} · ${formatMoney(matchedTarget.targetAmount, activeCurrency)}` : '已移除（未设置）'}。
                    </span>
                    <div className="toolbar-controls" style={{ marginTop: 8 }}>
                      <button
                        className="compact-button"
                        type="button"
                        onClick={handleRebaseDraftToServer}
                      >
                        保留草稿并基于最新数据编辑
                      </button>
                      <button
                        className="compact-button is-primary"
                        type="button"
                        onClick={handleAcceptServerTarget}
                      >
                        采用服务器最新值
                      </button>
                    </div>
                  </div>
                </div>
              ) : null}

              {pendingTargetAction ? (
                <div className="forecast-notice-banner" role="alert">
                  <WarningCircle size={16} />
                  <div>
                    <strong>当前目标金额有未保存修改</strong>
                    <span>
                      {pendingTargetAction.kind === 'close'
                        ? '关闭弹窗将放弃本次编辑。'
                        : pendingTargetAction.kind === 'period'
                          ? `切换至新周期 ${pendingTargetAction.nextPeriod.periodKey} 将放弃本次在 ${resolvedTargetPeriodKey} 的编辑。`
                          : '切换目标对象将放弃本次编辑。'}
                    </span>
                    <div className="toolbar-controls" style={{ marginTop: 8 }}>
                      <button
                        className="compact-button"
                        type="button"
                        onClick={() => setPendingTargetAction(null)}
                      >
                        继续编辑
                      </button>
                      <button
                        className="compact-button is-primary"
                        type="button"
                        onClick={() => applyPendingTargetAction(pendingTargetAction)}
                      >
                        {pendingTargetAction.kind === 'close'
                          ? '放弃修改并关闭'
                          : pendingTargetAction.kind === 'period'
                            ? `放弃修改并切换至 ${pendingTargetAction.nextPeriod.periodKey}`
                            : '放弃修改并切换'}
                      </button>
                    </div>
                  </div>
                </div>
              ) : null}

              <label>
                <span>目标金额（{modalCurrency}）</span>
                <input
                  type="number"
                  min="0.01"
                  step="0.01"
                  required
                  disabled={!hasTargetSnapshot || saveTargetMutation.isPending || (targetScope === 'OWNER' && !targetOwnerId)}
                  value={targetAmountInput}
                  onChange={(e) => {
                    if (!draftIdentityKey || !hasTargetSnapshot) return
                    const nextValue = e.target.value
                    if (hasActiveDraft) {
                      if (!isServerVersionChanged && nextValue.trim() === targetDraft.baseAmount) {
                        setTargetDraft(null)
                        return
                      }
                      setTargetDraft({ ...targetDraft, value: nextValue })
                      return
                    }
                    if (nextValue.trim() === serverAmountSnapshot) return
                    setTargetDraft({
                      key: draftIdentityKey,
                      value: nextValue,
                      baseId: serverId,
                      baseVersion: serverVersion,
                      baseAmount: serverAmountSnapshot,
                    })
                  }}
                  placeholder="例如 1000000"
                />
                <small className="muted-cell">
                  {!hasTargetSnapshot
                    ? '等待目标数据加载完成…'
                    : targetScope === 'OWNER' && !targetOwnerId
                      ? '请先选择销售负责人'
                      : matchedTarget
                        ? `当前已配置：${formatMoney(matchedTarget.targetAmount, modalCurrency)}（版本 v${matchedTarget.version}）`
                        : '当前对象尚未设置目标，保存后将创建新目标'}
                </small>
                {isTargetDirty && !isServerVersionChanged && targetDraft ? (
                  <small className="muted-cell" role="status">
                    当前有未保存修改（基于 {targetDraft.baseVersion != null ? `v${targetDraft.baseVersion} · ${formatMoney(Number(targetDraft.baseAmount), modalCurrency)}` : '未设置'}）
                  </small>
                ) : null}
              </label>

              <p className="muted-cell">
                口径说明：团队汇总视图优先使用已配置的“企业团队目标”；若未配置企业目标，则自动汇总成员个人目标，避免双重累计。
              </p>

              {saveTargetMutation.isError ? (
                <div role="alert">
                  <p className="inline-error">{saveTargetMutation.error.message}</p>
                  <button className="compact-button" type="button" onClick={handleRefreshTargets}>
                    刷新最新目标
                  </button>
                </div>
              ) : null}

              <div className="modal-actions">
                <button className="button button-secondary" type="button" onClick={requestCloseTargetModal}>取消</button>
                <button
                  className="button button-primary"
                  type="submit"
                  disabled={
                    saveTargetMutation.isPending
                    || !hasTargetSnapshot
                    || !resolvedTargetPeriodKey
                    || targetsQuery.isFetching
                    || targetsQuery.isError
                    || isServerVersionChanged
                    || (targetScope === 'OWNER' && !targetOwnerId)
                  }
                >
                  {saveTargetMutation.isPending ? '保存中…' : '保存目标'}
                </button>
              </div>
            </form>
          </div>
        </div>
      ) : null}
    </section>
  )
}

function targetPeriodLabel(periodType: 'MONTH' | 'QUARTER' | 'YEAR') {
  if (periodType === 'MONTH') return '月度'
  if (periodType === 'YEAR') return '年度'
  return '季度'
}

function findMatchingTarget(
  targets: SalesTarget[] | undefined,
  scope: 'TEAM' | 'OWNER',
  ownerId: string,
  periodType: 'MONTH' | 'QUARTER' | 'YEAR',
  periodKey: string,
): SalesTarget | undefined {
  if (!targets || !periodKey) return undefined
  if (scope === 'TEAM') {
    return targets.find(
      (item) => item.scopeType === 'TEAM'
        && item.ownerMemberId === null
        && item.periodType === periodType
        && item.periodKey === periodKey,
    )
  }
  if (!ownerId) return undefined
  return targets.find(
    (item) => item.scopeType === 'OWNER'
      && item.ownerMemberId === ownerId
      && item.periodType === periodType
      && item.periodKey === periodKey,
  )
}
