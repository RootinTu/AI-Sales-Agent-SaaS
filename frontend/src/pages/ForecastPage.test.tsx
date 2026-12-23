import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ForecastPage } from './ForecastPage'
import { resolvePeriodKeyInTimeZone } from './forecast-period'
import {
  exportForecastReport,
  getForecastOpportunities,
  getForecastOwners,
  getForecastSummary,
  getSalesTargets,
  upsertSalesTarget,
} from '../api/forecast-api'
import { getCustomerOwners } from '../api/customers-api'

const auth = vi.hoisted(() => ({ guest: false, role: 'ADMIN' }))
vi.mock('../auth/use-auth', () => ({
  useIsGuest: () => auth.guest,
  useAuth: () => ({ role: auth.guest ? 'GUEST' : auth.role, memberId: 'member-1' }),
}))
vi.mock('../api/forecast-api', () => ({
  getForecastSummary: vi.fn(),
  getForecastOwners: vi.fn(),
  getForecastOpportunities: vi.fn(),
  getSalesTargets: vi.fn(),
  upsertSalesTarget: vi.fn(),
  exportForecastReport: vi.fn(),
}))
vi.mock('../api/customers-api', () => ({
  getCustomerOwners: vi.fn(),
}))

function renderPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <ForecastPage />
    </QueryClientProvider>,
  )
}

describe('ForecastPage', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    auth.guest = false
    auth.role = 'ADMIN'
    vi.mocked(getForecastSummary).mockResolvedValue({
      periodType: 'QUARTER',
      periodKey: '2026-Q4',
      startDate: '2026-10-01',
      endDate: '2026-12-31',
      timezone: 'Asia/Shanghai',
      currency: 'CNY',
      availableCurrencies: ['CNY'],
      excludedOtherCurrencyCount: 0,
      targetAmount: 1_000_000,
      targetSource: 'TEAM',
      wonAmount: 200_000,
      commitAmount: 300_000,
      bestCaseAmount: 500_000,
      openPipelineAmount: 600_000,
      weightedPipelineAmount: 370_000,
      lostAmount: 500_000,
      actualAttainmentRate: 20,
      forecastAttainmentRate: 50,
      remainingTargetGap: 800_000,
      forecastGap: 500_000,
      pipelineCoverageRatio: 0.75,
      pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
      missingCloseDateOpenCount: 0,
      missingWonDateCount: 0,
      missingCurrencyCount: 0,
      canManageTargets: true,
      canViewAllOwners: true,
      generatedAt: '2026-12-22T09:00:00Z',
    })
    vi.mocked(getForecastOwners).mockResolvedValue([
      {
        ownerMemberId: 'member-1',
        ownerName: '陈默',
        targetAmount: 600_000,
        targetConfigured: true,
        wonAmount: 200_000,
        commitAmount: 300_000,
        bestCaseAmount: 500_000,
        openPipelineAmount: 600_000,
        weightedPipelineAmount: 370_000,
        actualAttainmentRate: 33.33,
        forecastAttainmentRate: 83.33,
        remainingTargetGap: 400_000,
        forecastGap: 100_000,
        pipelineCoverageRatio: 1.5,
        opportunityCount: 4,
      },
    ])
    vi.mocked(getForecastOpportunities).mockResolvedValue({
      content: [],
      page: 0,
      size: 10,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    })
    vi.mocked(getCustomerOwners).mockResolvedValue([
      { id: 'member-1', name: '陈默' },
      { id: 'member-2', name: '林悦' },
      { id: 'member-3', name: '周航' },
    ])
    vi.mocked(getSalesTargets).mockResolvedValue([
      {
        id: 't-team',
        scopeType: 'TEAM',
        ownerMemberId: null,
        ownerName: null,
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 1_000_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:00:00Z',
        version: 4,
      },
      {
        id: 't-a',
        scopeType: 'OWNER',
        ownerMemberId: 'member-1',
        ownerName: '陈默',
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 200_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:00:00Z',
        version: 2,
      },
      {
        id: 't-b',
        scopeType: 'OWNER',
        ownerMemberId: 'member-2',
        ownerName: '林悦',
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 300_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:00:00Z',
        version: 7,
      },
    ])
    vi.mocked(upsertSalesTarget).mockResolvedValue({
      id: 'target-1',
      scopeType: 'TEAM',
      ownerMemberId: null,
      ownerName: null,
      periodType: 'QUARTER',
      periodKey: '2026-Q4',
      periodStart: '2026-10-01',
      periodEnd: '2026-12-31',
      targetAmount: 1_200_000,
      currency: 'CNY',
      updatedAt: '2026-12-22T09:05:00Z',
      version: 1,
    })
    vi.mocked(exportForecastReport).mockResolvedValue('销售预测_2026-Q4.xlsx')
  })

  afterEach(() => {
    onlineManager.setOnline(true)
    cleanup()
  })

  it('renders live forecast metrics without demo badge and switches period via real API', async () => {
    renderPage()
    expect(await screen.findByText('50.0%')).toBeInTheDocument()
    expect(screen.queryByText('演示数据')).not.toBeInTheDocument()
    expect(screen.getByText(/实际完成率：20.0%/)).toBeInTheDocument()

    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: '本月' }))
    await waitFor(() => {
      expect(getForecastSummary).toHaveBeenCalledWith(expect.objectContaining({ periodType: 'MONTH' }))
    })
  })

  it('allows managers to save sales target and refreshes forecast data', async () => {
    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(1000000))
    await user.clear(input)
    await user.type(input, '1200000')
    await user.click(screen.getByRole('button', { name: '保存目标' }))

    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenCalledWith(expect.objectContaining({
        scopeType: 'TEAM',
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        targetAmount: 1200000,
        currency: 'CNY',
        version: 4,
      }))
    })
  })

  it('syncs target amount across team and owner switches, clears unset owner, and protects dirty edits', async () => {
    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    const input = screen.getByPlaceholderText('例如 1000000')

    // 1. 团队目标 100 万
    await waitFor(() => expect(input).toHaveValue(1000000))

    // 2. 切换至个人目标（默认陈默）-> 自动同步为 20 万
    await user.selectOptions(screen.getByLabelText('目标范围'), 'OWNER')
    await waitFor(() => expect(input).toHaveValue(200000))

    // 3. 切换至林悦 -> 自动同步为 30 万
    await user.selectOptions(screen.getByLabelText('目标销售负责人'), 'member-2')
    await waitFor(() => expect(input).toHaveValue(300000))

    // 4. 修改但未保存时切换 -> 弹出内联提醒；点「继续编辑」保留 35 万，点「放弃修改并切换」后才切到未设置的周航并清空输入框
    await user.clear(input)
    await user.type(input, '350000')
    await user.selectOptions(screen.getByLabelText('目标销售负责人'), 'member-3')
    expect(await screen.findByText('当前目标金额有未保存修改')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '继续编辑' }))
    expect(input).toHaveValue(350000)

    await user.selectOptions(screen.getByLabelText('目标销售负责人'), 'member-3')
    await user.click(screen.getByRole('button', { name: '放弃修改并切换' }))
    await waitFor(() => expect(input).toHaveValue(null))

    // 5. 为未设置的周航保存新目标时携带 version: null
    await user.type(input, '150000')
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenCalledWith(expect.objectContaining({
        scopeType: 'OWNER',
        ownerMemberId: 'member-3',
        targetAmount: 150000,
        version: null,
      }))
    })
  })

  it('disables saving while targets are loading or failed and shows conflict refresh action', async () => {
    let resolveTargets!: (value: Awaited<ReturnType<typeof getSalesTargets>>) => void
    vi.mocked(getSalesTargets).mockImplementationOnce(() => new Promise((resolve) => { resolveTargets = resolve }))

    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    expect(screen.getByRole('button', { name: '保存目标' })).toBeDisabled()

    resolveTargets([])
    await waitFor(() => expect(screen.getByRole('button', { name: '保存目标' })).toBeEnabled())

    // 目标加载失败时禁止保存
    vi.mocked(getSalesTargets).mockRejectedValueOnce(new Error('目标接口超时'))
    await user.click(screen.getByRole('button', { name: '取消' }))
    await user.click(screen.getByRole('button', { name: /设置目标/ }))
    expect(await screen.findByText('目标数据加载失败，暂不可保存')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '保存目标' })).toBeDisabled()

    // 恢复加载后模拟 409 冲突 -> 点击「刷新最新目标」触发超时失败 -> 重试成功拿到 v5（120 万）-> 保留草稿 135 万并展示冲突选项 -> 基于 v5 保存
    await user.click(screen.getByRole('button', { name: '重试加载' }))
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(1000000))
    await user.clear(input)
    await user.type(input, '1350000')

    vi.mocked(upsertSalesTarget).mockRejectedValueOnce(new Error('销售目标已被其他成员修改，请刷新后重试'))
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    expect(await screen.findByText(/销售目标已被其他成员修改/)).toBeInTheDocument()

    // 刷新最新目标第一次超时失败 -> 不得清除草稿 1350000
    vi.mocked(getSalesTargets).mockRejectedValueOnce(new Error('刷新目标接口超时'))
    await user.click(screen.getByRole('button', { name: '刷新最新目标' }))
    expect(await screen.findByText('目标数据加载失败，暂不可保存')).toBeInTheDocument()
    expect(screen.getByText(/当前未保存草稿已保留/)).toBeInTheDocument()
    expect(input).toHaveValue(1350000)
    expect(screen.getByRole('button', { name: '保存目标' })).toBeDisabled()

    // 点击重试加载成功，服务端已变更为 v5（1200000）-> 仍保留草稿 1350000 并给出冲突处理选项
    vi.mocked(getSalesTargets).mockResolvedValueOnce([
      {
        id: 't-team',
        scopeType: 'TEAM',
        ownerMemberId: null,
        ownerName: null,
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 1_200_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:10:00Z',
        version: 5,
      },
    ])
    await user.click(screen.getByRole('button', { name: '重试加载' }))
    expect(await screen.findByText('服务器目标已更新，存在版本冲突')).toBeInTheDocument()
    expect(input).toHaveValue(1350000)
    expect(screen.getByRole('button', { name: '保存目标' })).toBeDisabled()

    // 明确基于最新数据编辑后以 version=5 提交 1350000
    await user.click(screen.getByRole('button', { name: '保留草稿并基于最新数据编辑' }))
    expect(input).toHaveValue(1350000)
    expect(screen.getByRole('button', { name: '保存目标' })).toBeEnabled()
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenLastCalledWith(expect.objectContaining({
        scopeType: 'TEAM',
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        targetAmount: 1350000,
        currency: 'CNY',
        version: 5,
      }))
    })
  })

  it('keeps draft across 409 -> failed refresh -> retry and only clears it when explicitly adopting server value', async () => {
    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(1000000))

    await user.clear(input)
    await user.type(input, '1350000')

    vi.mocked(upsertSalesTarget).mockRejectedValueOnce(new Error('销售目标已被其他成员修改，请刷新后重试'))
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    expect(await screen.findByText(/销售目标已被其他成员修改/)).toBeInTheDocument()

    // 刷新失败后先重试返回同一版本 v4 -> 仍保留 1350000 及未保存提示，不回退 1000000
    vi.mocked(getSalesTargets).mockRejectedValueOnce(new Error('网络超时'))
    await user.click(screen.getByRole('button', { name: '刷新最新目标' }))
    expect(await screen.findByText(/当前未保存草稿已保留/)).toBeInTheDocument()
    expect(input).toHaveValue(1350000)

    await user.click(screen.getByRole('button', { name: '重试加载' }))
    await waitFor(() => expect(screen.queryByText('目标数据加载失败，暂不可保存')).not.toBeInTheDocument())
    expect(input).toHaveValue(1350000)
    expect(screen.getByText(/当前有未保存修改/)).toBeInTheDocument()

    // 再次保存 409 -> 刷新超时 -> 重试拉回新版本 v6（1280000）-> 明确点击「采用服务器最新值」后才切换为 1280000
    vi.mocked(upsertSalesTarget).mockRejectedValueOnce(new Error('销售目标已被其他成员修改，请刷新后重试'))
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    expect(await screen.findByText(/销售目标已被其他成员修改/)).toBeInTheDocument()

    vi.mocked(getSalesTargets).mockRejectedValueOnce(new Error('504 Gateway Timeout'))
    await user.click(screen.getByRole('button', { name: '刷新最新目标' }))
    expect(await screen.findByText(/当前未保存草稿已保留/)).toBeInTheDocument()
    expect(input).toHaveValue(1350000)

    vi.mocked(getSalesTargets).mockResolvedValueOnce([
      {
        id: 't-team',
        scopeType: 'TEAM',
        ownerMemberId: null,
        ownerName: null,
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 1_280_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:30:00Z',
        version: 6,
      },
    ])
    await user.click(screen.getByRole('button', { name: '重试加载' }))
    expect(await screen.findByText('服务器目标已更新，存在版本冲突')).toBeInTheDocument()
    expect(input).toHaveValue(1350000)

    await user.click(screen.getByRole('button', { name: '采用服务器最新值' }))
    await waitFor(() => expect(input).toHaveValue(1280000))
    expect(screen.queryByText('服务器目标已更新，存在版本冲突')).not.toBeInTheDocument()
    expect(screen.queryByText(/当前有未保存修改/)).not.toBeInTheDocument()
  })

  it('resolves cross-month, cross-quarter, and cross-year period keys strictly in enterprise timezone', () => {
    // 跨月边界：2026-05-01T01:00:00Z -> 上海 2026-05-01 09:00；纽约 2026-04-30 21:00
    expect(resolvePeriodKeyInTimeZone('MONTH', 'Asia/Shanghai', '2026-05-01T01:00:00Z')).toBe('2026-05')
    expect(resolvePeriodKeyInTimeZone('MONTH', 'America/New_York', '2026-05-01T01:00:00Z')).toBe('2026-04')
    expect(resolvePeriodKeyInTimeZone('MONTH', 'UTC', '2026-05-01T01:00:00Z')).toBe('2026-05')

    // 跨季度边界（Codex 复现）：2026-10-01T01:00:00Z -> 上海 2026-Q4；纽约 2026-Q3
    expect(resolvePeriodKeyInTimeZone('QUARTER', 'Asia/Shanghai', '2026-10-01T01:00:00Z')).toBe('2026-Q4')
    expect(resolvePeriodKeyInTimeZone('QUARTER', 'America/New_York', '2026-10-01T01:00:00Z')).toBe('2026-Q3')
    expect(resolvePeriodKeyInTimeZone('QUARTER', 'Europe/London', '2026-10-01T01:00:00Z')).toBe('2026-Q4')

    // 跨年边界：2026-12-31T20:00:00Z -> 上海/奥克兰已进入 2027-01 / 2027-Q1 / 2027；纽约/UTC 仍在 2026-12 / 2026-Q4 / 2026
    expect(resolvePeriodKeyInTimeZone('YEAR', 'Asia/Shanghai', '2026-12-31T20:00:00Z')).toBe('2027')
    expect(resolvePeriodKeyInTimeZone('QUARTER', 'Asia/Shanghai', '2026-12-31T20:00:00Z')).toBe('2027-Q1')
    expect(resolvePeriodKeyInTimeZone('MONTH', 'Asia/Shanghai', '2026-12-31T20:00:00Z')).toBe('2027-01')
    expect(resolvePeriodKeyInTimeZone('QUARTER', 'Pacific/Auckland', '2026-12-31T20:00:00Z')).toBe('2027-Q1')
    expect(resolvePeriodKeyInTimeZone('YEAR', 'America/New_York', '2026-12-31T20:00:00Z')).toBe('2026')
    expect(resolvePeriodKeyInTimeZone('QUARTER', 'America/New_York', '2026-12-31T20:00:00Z')).toBe('2026-Q4')
    expect(resolvePeriodKeyInTimeZone('MONTH', 'America/New_York', '2026-12-31T20:00:00Z')).toBe('2026-12')
    expect(resolvePeriodKeyInTimeZone('YEAR', 'UTC', '2026-12-31T20:00:00Z')).toBe('2026')
  })

  it('keeps displayed, queried, and submitted target period identical under custom range across timezones (configured & unset)', async () => {
    // 模拟浏览器本地 Date 返回纽约 2026-09-30（2026-Q3），而企业时区为 Asia/Shanghai（2026-10-01 -> 2026-Q4）
    const getFullYearSpy = vi.spyOn(Date.prototype, 'getFullYear').mockReturnValue(2026)
    const getMonthSpy = vi.spyOn(Date.prototype, 'getMonth').mockReturnValue(8) // 9月 -> Q3
    try {
      vi.mocked(getForecastSummary).mockImplementation(async (query) => {
        if (query.periodType === 'CUSTOM') {
          return {
            periodType: 'CUSTOM',
            periodKey: `${query.startDate}_${query.endDate}`,
            startDate: query.startDate ?? '2026-09-01',
            endDate: query.endDate ?? '2026-09-30',
            timezone: 'Asia/Shanghai',
            currency: 'CNY',
            availableCurrencies: ['CNY'],
            excludedOtherCurrencyCount: 0,
            targetAmount: null,
            targetSource: 'CUSTOM_PERIOD_UNSET',
            wonAmount: 100_000,
            commitAmount: 50_000,
            bestCaseAmount: 80_000,
            openPipelineAmount: 90_000,
            weightedPipelineAmount: 60_000,
            lostAmount: 0,
            actualAttainmentRate: null,
            forecastAttainmentRate: null,
            remainingTargetGap: null,
            forecastGap: null,
            pipelineCoverageRatio: null,
            pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
            missingCloseDateOpenCount: 0,
            missingWonDateCount: 0,
            missingCurrencyCount: 0,
            canManageTargets: true,
            canViewAllOwners: true,
            generatedAt: '2026-10-01T01:00:00Z',
          }
        }
        return {
          periodType: query.periodType,
          periodKey: query.periodType === 'MONTH' ? '2026-10' : query.periodType === 'YEAR' ? '2027' : '2026-Q4',
          targetPeriodType: query.periodType,
          targetPeriodKey: query.periodType === 'MONTH' ? '2026-10' : query.periodType === 'YEAR' ? '2027' : '2026-Q4',
          startDate: '2026-10-01',
          endDate: '2026-12-31',
          timezone: 'Asia/Shanghai',
          currency: 'CNY',
          availableCurrencies: ['CNY'],
          excludedOtherCurrencyCount: 0,
          targetAmount: 1_000_000,
          targetSource: 'TEAM_CONFIGURED',
          wonAmount: 200_000,
          commitAmount: 300_000,
          bestCaseAmount: 500_000,
          openPipelineAmount: 600_000,
          weightedPipelineAmount: 370_000,
          lostAmount: 0,
          actualAttainmentRate: 20,
          forecastAttainmentRate: 50,
          remainingTargetGap: 800_000,
          forecastGap: 500_000,
          pipelineCoverageRatio: 0.75,
          pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
          missingCloseDateOpenCount: 0,
          missingWonDateCount: 0,
          missingCurrencyCount: 0,
          canManageTargets: true,
          canViewAllOwners: true,
          generatedAt: '2026-10-01T01:00:00Z',
        }
      })

      renderPage()
      const user = userEvent.setup()
      await screen.findByText('50.0%')

      // 1. 切换至自定义范围，打开目标设置（已配置 2026-Q4 目标）
      await user.click(screen.getByRole('button', { name: '自定义' }))
      await waitFor(() => {
        expect(getForecastSummary).toHaveBeenCalledWith(expect.objectContaining({ periodType: 'CUSTOM' }))
      })
      await user.click(screen.getByRole('button', { name: /设置目标/ }))

      // 弹窗头部与说明必须显示 2026-Q4，绝不显示纽约本地的 2026-Q3
      expect(await screen.findByText(/标准目标周期：2026-Q4（季度 · Asia\/Shanghai）/)).toBeInTheDocument()
      expect(screen.getByText(/当前实际配置的是企业时区（Asia\/Shanghai）对应的标准季度目标：2026-Q4/)).toBeInTheDocument()
      expect(screen.queryByText(/2026-Q3/)).not.toBeInTheDocument()
      await waitFor(() => {
        expect(getSalesTargets).toHaveBeenCalledWith({
          periodType: 'QUARTER',
          periodKey: '2026-Q4',
          currency: 'CNY',
        })
      })

      const input = screen.getByPlaceholderText('例如 1000000')
      await waitFor(() => expect(input).toHaveValue(1000000))
      await user.clear(input)
      await user.type(input, '1250000')
      await user.click(screen.getByRole('button', { name: '保存目标' }))
      await waitFor(() => {
        expect(upsertSalesTarget).toHaveBeenCalledWith(expect.objectContaining({
          scopeType: 'TEAM',
          periodType: 'QUARTER',
          periodKey: '2026-Q4',
          targetAmount: 1250000,
          version: 4,
        }))
      })

      // 2. 自定义范围 + 跨年边界（2026-12-31T20:00:00Z）+ 未配置目标：
      //    企业时区 Asia/Shanghai（2027-Q1）下显示、查询、新建提交均为 2027-Q1 且 version: null
      vi.mocked(getForecastSummary).mockResolvedValue({
        periodType: 'CUSTOM',
        periodKey: '2026-12-01_2026-12-31',
        targetPeriodType: 'QUARTER',
        targetPeriodKey: '2027-Q1',
        startDate: '2026-12-01',
        endDate: '2026-12-31',
        timezone: 'Asia/Shanghai',
        currency: 'CNY',
        availableCurrencies: ['CNY'],
        excludedOtherCurrencyCount: 0,
        targetAmount: null,
        targetSource: 'CUSTOM_PERIOD_UNSET',
        wonAmount: 0,
        commitAmount: 0,
        bestCaseAmount: 0,
        openPipelineAmount: 0,
        weightedPipelineAmount: 0,
        lostAmount: 0,
        actualAttainmentRate: null,
        forecastAttainmentRate: null,
        remainingTargetGap: null,
        forecastGap: null,
        pipelineCoverageRatio: null,
        pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
        missingCloseDateOpenCount: 0,
        missingWonDateCount: 0,
        missingCurrencyCount: 0,
        canManageTargets: true,
        canViewAllOwners: true,
        generatedAt: '2026-12-31T20:00:00Z',
      })
      vi.mocked(getSalesTargets).mockResolvedValue([])
      await user.click(screen.getByRole('button', { name: '刷新' }))
      await waitFor(() => {
        expect(screen.getByText(/2026-12-01 至 2026-12-31/)).toBeInTheDocument()
      })
      await user.click(screen.getByRole('button', { name: /设置目标/ }))
      expect(await screen.findByText(/标准目标周期：2027-Q1（季度 · Asia\/Shanghai）/)).toBeInTheDocument()
      await waitFor(() => {
        expect(getSalesTargets).toHaveBeenLastCalledWith({
          periodType: 'QUARTER',
          periodKey: '2027-Q1',
          currency: 'CNY',
        })
      })
      const unsetInput = screen.getByPlaceholderText('例如 1000000')
      await waitFor(() => expect(unsetInput).toHaveValue(null))
      await user.type(unsetInput, '880000')
      await user.click(screen.getByRole('button', { name: '保存目标' }))
      await waitFor(() => {
        expect(upsertSalesTarget).toHaveBeenLastCalledWith(expect.objectContaining({
          scopeType: 'TEAM',
          periodType: 'QUARTER',
          periodKey: '2027-Q1',
          targetAmount: 880000,
          currency: 'CNY',
          version: null,
        }))
      })

      // 3. 同一跨年时刻（2026-12-31T20:00:00Z）切换到纽约企业时区（America/New_York -> 2026-Q4），未配置目标显示与提交均为 2026-Q4
      vi.mocked(getForecastSummary).mockResolvedValue({
        periodType: 'CUSTOM',
        periodKey: '2026-12-01_2026-12-31',
        targetPeriodType: 'QUARTER',
        targetPeriodKey: '2026-Q4',
        startDate: '2026-12-01',
        endDate: '2026-12-31',
        timezone: 'America/New_York',
        currency: 'USD',
        availableCurrencies: ['USD'],
        excludedOtherCurrencyCount: 0,
        targetAmount: null,
        targetSource: 'CUSTOM_PERIOD_UNSET',
        wonAmount: 0,
        commitAmount: 0,
        bestCaseAmount: 0,
        openPipelineAmount: 0,
        weightedPipelineAmount: 0,
        lostAmount: 0,
        actualAttainmentRate: null,
        forecastAttainmentRate: null,
        remainingTargetGap: null,
        forecastGap: null,
        pipelineCoverageRatio: null,
        pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
        missingCloseDateOpenCount: 0,
        missingWonDateCount: 0,
        missingCurrencyCount: 0,
        canManageTargets: true,
        canViewAllOwners: true,
        generatedAt: '2026-12-31T20:00:00Z',
      })
      vi.mocked(getSalesTargets).mockResolvedValue([])
      await user.click(screen.getByRole('button', { name: '刷新' }))
      await waitFor(() => {
        expect(screen.getByText(/America\/New_York/)).toBeInTheDocument()
      })
      await user.click(screen.getByRole('button', { name: /设置目标/ }))
      expect(await screen.findByText(/标准目标周期：2026-Q4（季度 · America\/New_York）/)).toBeInTheDocument()
      const nyInput = screen.getByPlaceholderText('例如 1000000')
      await waitFor(() => expect(nyInput).toHaveValue(null))
      await user.type(nyInput, '500000')
      await user.click(screen.getByRole('button', { name: '保存目标' }))
      await waitFor(() => {
        expect(upsertSalesTarget).toHaveBeenLastCalledWith(expect.objectContaining({
          scopeType: 'TEAM',
          periodType: 'QUARTER',
          periodKey: '2026-Q4',
          targetAmount: 500000,
          version: null,
        }))
      })
    }
    finally {
      getFullYearSpy.mockRestore()
      getMonthSpy.mockRestore()
    }
  })

  it('separates full forecast export from filtered drilldown export', async () => {
    renderPage()
    const user = userEvent.setup()
    await screen.findByText('50.0%')

    // 顶部按钮导出完整预测报表 (bucket = ALL)
    await user.click(screen.getByRole('button', { name: /导出完整预测报表/ }))
    await waitFor(() => {
      expect(exportForecastReport).toHaveBeenCalledWith(expect.objectContaining({
        bucket: 'ALL',
      }), 'xlsx')
    })

    // 点击负责人下钻并切换至「已输单」，再导出当前筛选明细
    await user.click(screen.getByRole('button', { name: /陈默/ }))
    await user.click(screen.getByRole('button', { name: '已输单' }))
    await user.click(screen.getByRole('button', { name: /导出当前筛选明细/ }))
    await waitFor(() => {
      expect(exportForecastReport).toHaveBeenCalledWith(expect.objectContaining({
        ownerId: 'member-1',
        bucket: 'LOST',
      }), 'xlsx')
    })
  })

  it('displays error and retry without falling back to mock data on API failure', async () => {
    vi.mocked(getForecastSummary).mockRejectedValueOnce(new Error('预测接口暂时不可用'))
    renderPage()
    expect(await screen.findByText('销售预测加载失败')).toBeInTheDocument()
    expect(screen.getByText('预测接口暂时不可用')).toBeInTheDocument()
    expect(screen.queryByText('演示数据')).not.toBeInTheDocument()
  })

  it('preserves dirty target draft across offline/online reconnect and background refetch', async () => {
    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(1000000))

    // 切换到林悦（300000, v7）并修改为未保存草稿 350000
    await user.selectOptions(screen.getByLabelText('目标范围'), 'OWNER')
    await user.selectOptions(screen.getByLabelText('目标销售负责人'), 'member-2')
    await waitFor(() => expect(input).toHaveValue(300000))
    await user.clear(input)
    await user.type(input, '350000')
    expect(await screen.findByText(/当前有未保存修改/)).toBeInTheDocument()

    // 模拟断网再重连，后台重新拉取到同一服务器版本 v7（300000）
    const callsBeforeReconnect = vi.mocked(getSalesTargets).mock.calls.length
    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })
    await waitFor(() => {
      expect(vi.mocked(getSalesTargets).mock.calls.length).toBeGreaterThan(callsBeforeReconnect)
    })
    // 等待重连后台刷新结束，草稿与未保存提示必须保留
    await waitFor(() => {
      expect(screen.queryByText('正在后台同步最新目标…')).not.toBeInTheDocument()
    })
    expect(input).toHaveValue(350000)
    expect(screen.getByText(/当前有未保存修改/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '保存目标' })).toBeEnabled()

    // 切换仍会拦截未保存草稿
    await user.selectOptions(screen.getByLabelText('目标销售负责人'), 'member-3')
    expect(await screen.findByText('当前目标金额有未保存修改')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '继续编辑' }))
    expect(input).toHaveValue(350000)
  })

  it('syncs latest data when clean and alerts conflict without losing draft when server version changes', async () => {
    const baseTargets = [
      {
        id: 't-team',
        scopeType: 'TEAM' as const,
        ownerMemberId: null,
        ownerName: null,
        periodType: 'QUARTER' as const,
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 1_000_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:00:00Z',
        version: 4,
      },
      {
        id: 't-b',
        scopeType: 'OWNER' as const,
        ownerMemberId: 'member-2',
        ownerName: '林悦',
        periodType: 'QUARTER' as const,
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 300_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:00:00Z',
        version: 7,
      },
    ]
    const updatedTargets = [
      { ...baseTargets[0], targetAmount: 1_100_000, updatedAt: '2026-12-22T09:10:00Z', version: 5 },
      { ...baseTargets[1], targetAmount: 420_000, updatedAt: '2026-12-22T09:10:00Z', version: 8 },
    ]
    vi.mocked(getSalesTargets).mockResolvedValue(baseTargets)

    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(1000000))

    // 1. 未编辑时断网重连刷新 -> 自动同步最新服务器值 1,100,000（v5）
    vi.mocked(getSalesTargets).mockResolvedValue(updatedTargets)
    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })
    await waitFor(() => expect(input).toHaveValue(1100000))
    expect(screen.getByText(/版本 v5/)).toBeInTheDocument()
    expect(screen.queryByText(/服务器目标已更新，存在版本冲突/)).not.toBeInTheDocument()

    // 2. 切到林悦（420,000, v8）并编辑为 450,000，后台刷新返回 v9（480,000）-> 保留草稿并提示冲突且禁用保存
    await user.selectOptions(screen.getByLabelText('目标范围'), 'OWNER')
    await user.selectOptions(screen.getByLabelText('目标销售负责人'), 'member-2')
    await waitFor(() => expect(input).toHaveValue(420000))
    await user.clear(input)
    await user.type(input, '450000')

    vi.mocked(getSalesTargets).mockResolvedValue([
      updatedTargets[0],
      { ...updatedTargets[1], targetAmount: 480_000, updatedAt: '2026-12-22T09:20:00Z', version: 9 },
    ])
    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })

    expect(await screen.findByText('服务器目标已更新，存在版本冲突')).toBeInTheDocument()
    expect(input).toHaveValue(450000)
    expect(screen.getByRole('button', { name: '保存目标' })).toBeDisabled()

    // 3. 选择「保留草稿并基于最新数据编辑」后保存，使用最新 version: 9
    await user.click(screen.getByRole('button', { name: '保留草稿并基于最新数据编辑' }))
    expect(input).toHaveValue(450000)
    expect(screen.queryByText('服务器目标已更新，存在版本冲突')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenCalledWith(expect.objectContaining({
        scopeType: 'OWNER',
        ownerMemberId: 'member-2',
        targetAmount: 450000,
        currency: 'CNY',
        version: 9,
      }))
    })
  })

  it('allows discarding conflicted draft to adopt latest server value', async () => {
    vi.mocked(getSalesTargets).mockResolvedValue([
      {
        id: 't-team',
        scopeType: 'TEAM',
        ownerMemberId: null,
        ownerName: null,
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 1_000_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:00:00Z',
        version: 4,
      },
    ])

    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(1000000))

    await user.clear(input)
    await user.type(input, '1050000')

    vi.mocked(getSalesTargets).mockResolvedValue([
      {
        id: 't-team',
        scopeType: 'TEAM',
        ownerMemberId: null,
        ownerName: null,
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        periodStart: '2026-10-01',
        periodEnd: '2026-12-31',
        targetAmount: 1_300_000,
        currency: 'CNY',
        updatedAt: '2026-12-22T09:15:00Z',
        version: 5,
      },
    ])
    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })

    expect(await screen.findByText('服务器目标已更新，存在版本冲突')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '采用服务器最新值' }))
    await waitFor(() => expect(input).toHaveValue(1300000))
    expect(screen.queryByText('服务器目标已更新，存在版本冲突')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '保存目标' })).toBeEnabled()
  })

  it('locks editing period on modal open across cross-year quarter rollover reconnect (2026-Q4 -> 2027-Q1)', async () => {
    let activePeriodKey = '2026-Q4'
    vi.mocked(getForecastSummary).mockImplementation(async () => ({
      periodType: 'QUARTER',
      periodKey: activePeriodKey,
      targetPeriodType: 'QUARTER',
      targetPeriodKey: activePeriodKey,
      startDate: activePeriodKey === '2027-Q1' ? '2027-01-01' : '2026-10-01',
      endDate: activePeriodKey === '2027-Q1' ? '2027-03-31' : '2026-12-31',
      timezone: 'Asia/Shanghai',
      currency: 'CNY',
      availableCurrencies: ['CNY'],
      excludedOtherCurrencyCount: 0,
      targetAmount: 1_000_000,
      targetSource: 'TEAM_CONFIGURED',
      wonAmount: 200_000,
      commitAmount: 300_000,
      bestCaseAmount: 500_000,
      openPipelineAmount: 600_000,
      weightedPipelineAmount: 370_000,
      lostAmount: 0,
      actualAttainmentRate: 20,
      forecastAttainmentRate: 50,
      remainingTargetGap: 800_000,
      forecastGap: 500_000,
      pipelineCoverageRatio: 0.75,
      pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
      missingCloseDateOpenCount: 0,
      missingWonDateCount: 0,
      missingCurrencyCount: 0,
      canManageTargets: true,
      canViewAllOwners: true,
      generatedAt: activePeriodKey === '2027-Q1' ? '2027-01-01T00:05:00Z' : '2026-12-31T15:55:00Z',
    }))
    vi.mocked(getSalesTargets).mockImplementation(async (params) => {
      if (params.periodKey === '2027-Q1') return []
      return [
        {
          id: 't-team-q4',
          scopeType: 'TEAM',
          ownerMemberId: null,
          ownerName: null,
          periodType: 'QUARTER',
          periodKey: '2026-Q4',
          periodStart: '2026-10-01',
          periodEnd: '2026-12-31',
          targetAmount: 1_000_000,
          currency: 'CNY',
          updatedAt: '2026-12-22T09:00:00Z',
          version: 4,
        },
        {
          id: 't-b-q4',
          scopeType: 'OWNER',
          ownerMemberId: 'member-2',
          ownerName: '林悦',
          periodType: 'QUARTER',
          periodKey: '2026-Q4',
          periodStart: '2026-10-01',
          periodEnd: '2026-12-31',
          targetAmount: 300_000,
          currency: 'CNY',
          updatedAt: '2026-12-22T09:00:00Z',
          version: 7,
        },
      ]
    })

    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /设置目标/ }))
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(1000000))

    // 1. 切至林悦（2026-Q4 个人目标 300000）并编辑为未保存草稿 350000
    await user.selectOptions(screen.getByLabelText('目标范围'), 'OWNER')
    await user.selectOptions(screen.getByLabelText('目标销售负责人'), 'member-2')
    await waitFor(() => expect(input).toHaveValue(300000))
    await user.clear(input)
    await user.type(input, '350000')
    expect(await screen.findByText(/当前有未保存修改/)).toBeInTheDocument()

    // 2. 模拟断网，期间企业跨年进入 2027-Q1，再重连重新获取 summary 与 targets
    const targetCallsBefore = vi.mocked(getSalesTargets).mock.calls.length
    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    activePeriodKey = '2027-Q1'
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })

    // 3. 提示企业已进入 2027-Q1，但弹窗仍锁定原周期 2026-Q4、目标查询仍查 2026-Q4、草稿 350000 与未保存提示完好
    expect(await screen.findByText('企业当前周期已切换至 2027-Q1')).toBeInTheDocument()
    await waitFor(() => {
      expect(vi.mocked(getSalesTargets).mock.calls.length).toBeGreaterThan(targetCallsBefore)
    })
    expect(screen.getByText(/周期：2026-Q4（Asia\/Shanghai）/)).toBeInTheDocument()
    expect(getSalesTargets).not.toHaveBeenCalledWith(expect.objectContaining({ periodKey: '2027-Q1' }))
    expect(input).toHaveValue(350000)
    expect(screen.getByText(/当前有未保存修改/)).toBeInTheDocument()

    // 4. 点击取消不得直接关闭弹窗，必须触发未保存草稿保护
    await user.click(screen.getByRole('button', { name: '取消' }))
    expect(await screen.findByText('当前目标金额有未保存修改')).toBeInTheDocument()
    expect(screen.getByRole('dialog', { name: '设置销售目标' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '继续编辑' }))
    expect(input).toHaveValue(350000)

    // 5. 点击切换至新周期 2027-Q1 同样触发未保存保护；取消切换后保存仍严格提交至原周期 2026-Q4（绝不误交至 2027-Q1）
    await user.click(screen.getByRole('button', { name: '切换至新周期 2027-Q1' }))
    expect(await screen.findByText(/切换至新周期 2027-Q1 将放弃本次在 2026-Q4 的编辑/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '继续编辑' }))
    expect(input).toHaveValue(350000)

    await user.click(screen.getByRole('button', { name: '保存目标' }))
    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenCalledWith(expect.objectContaining({
        scopeType: 'OWNER',
        ownerMemberId: 'member-2',
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        targetAmount: 350000,
        currency: 'CNY',
        version: 7,
      }))
    })
    expect(upsertSalesTarget).not.toHaveBeenCalledWith(expect.objectContaining({ periodKey: '2027-Q1' }))
  })

  it('protects unset target draft across cross-month reconnect (2026-04 -> 2026-05) and switches cleanly only after confirmation', async () => {
    let activeMonth = '2026-04'
    vi.mocked(getForecastSummary).mockImplementation(async (query) => ({
      periodType: query.periodType,
      periodKey: query.periodType === 'MONTH' ? activeMonth : '2026-Q2',
      targetPeriodType: query.periodType === 'MONTH' ? 'MONTH' : 'QUARTER',
      targetPeriodKey: query.periodType === 'MONTH' ? activeMonth : '2026-Q2',
      startDate: activeMonth === '2026-05' ? '2026-05-01' : '2026-04-01',
      endDate: activeMonth === '2026-05' ? '2026-05-31' : '2026-04-30',
      timezone: 'Asia/Shanghai',
      currency: 'CNY',
      availableCurrencies: ['CNY'],
      excludedOtherCurrencyCount: 0,
      targetAmount: null,
      targetSource: 'UNSET',
      wonAmount: 0,
      commitAmount: 0,
      bestCaseAmount: 0,
      openPipelineAmount: 0,
      weightedPipelineAmount: 0,
      lostAmount: 0,
      actualAttainmentRate: null,
      forecastAttainmentRate: null,
      remainingTargetGap: null,
      forecastGap: null,
      pipelineCoverageRatio: null,
      pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
      missingCloseDateOpenCount: 0,
      missingWonDateCount: 0,
      missingCurrencyCount: 0,
      canManageTargets: true,
      canViewAllOwners: true,
      generatedAt: activeMonth === '2026-05' ? '2026-05-01T00:10:00Z' : '2026-04-30T15:50:00Z',
    }))
    vi.mocked(getSalesTargets).mockImplementation(async (params) => {
      if (params.periodType === 'MONTH' && params.periodKey === '2026-05') {
        return [
          {
            id: 't-may',
            scopeType: 'TEAM',
            ownerMemberId: null,
            ownerName: null,
            periodType: 'MONTH',
            periodKey: '2026-05',
            periodStart: '2026-05-01',
            periodEnd: '2026-05-31',
            targetAmount: 600_000,
            currency: 'CNY',
            updatedAt: '2026-05-01T00:05:00Z',
            version: 1,
          },
        ]
      }
      return []
    })

    renderPage()
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: '本月' }))
    await waitFor(() => expect(getForecastSummary).toHaveBeenCalledWith(expect.objectContaining({ periodType: 'MONTH' })))
    await user.click(screen.getByRole('button', { name: /设置目标/ }))

    expect(await screen.findByText(/周期：2026-04（Asia\/Shanghai）/)).toBeInTheDocument()
    const input = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(input).toHaveValue(null))

    // 在未配置目标的 2026-04 输入草稿 450000
    await user.type(input, '450000')
    expect(await screen.findByText(/当前有未保存修改/)).toBeInTheDocument()

    // 跨月断网重连 -> 2026-05
    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    activeMonth = '2026-05'
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })

    expect(await screen.findByText('企业当前周期已切换至 2026-05')).toBeInTheDocument()
    expect(screen.getByText(/周期：2026-04（Asia\/Shanghai）/)).toBeInTheDocument()
    expect(input).toHaveValue(450000)

    // 显式确认放弃修改并切换至新周期 2026-05 -> 加载 2026-05 的服务端目标 600000（不携带旧草稿 450000）
    await user.click(screen.getByRole('button', { name: '切换至新周期 2026-05' }))
    await user.click(await screen.findByRole('button', { name: '放弃修改并切换至 2026-05' }))

    expect(await screen.findByText(/周期：2026-05（Asia\/Shanghai）/)).toBeInTheDocument()
    await waitFor(() => {
      expect(getSalesTargets).toHaveBeenCalledWith({
        periodType: 'MONTH',
        periodKey: '2026-05',
        currency: 'CNY',
      })
    })
    await waitFor(() => expect(input).toHaveValue(600000))

    // 在新周期编辑后提交，显示周期、查询周期、提交周期全部为 2026-05
    await user.clear(input)
    await user.type(input, '650000')
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenLastCalledWith(expect.objectContaining({
        scopeType: 'TEAM',
        periodType: 'MONTH',
        periodKey: '2026-05',
        targetAmount: 650000,
        version: 1,
      }))
    })
  })

  it('handles cross-year unset draft retention (2026 -> 2027) and clean cross-quarter switch without leaking old amount', async () => {
    let activeYear = '2026'
    let activeQuarter = '2026-Q3'
    vi.mocked(getForecastSummary).mockImplementation(async (query) => {
      if (query.periodType === 'YEAR') {
        return {
          periodType: 'YEAR',
          periodKey: activeYear,
          targetPeriodType: 'YEAR',
          targetPeriodKey: activeYear,
          startDate: `${activeYear}-01-01`,
          endDate: `${activeYear}-12-31`,
          timezone: 'Asia/Shanghai',
          currency: 'CNY',
          availableCurrencies: ['CNY'],
          excludedOtherCurrencyCount: 0,
          targetAmount: null,
          targetSource: 'UNSET',
          wonAmount: 0,
          commitAmount: 0,
          bestCaseAmount: 0,
          openPipelineAmount: 0,
          weightedPipelineAmount: 0,
          lostAmount: 0,
          actualAttainmentRate: null,
          forecastAttainmentRate: null,
          remainingTargetGap: null,
          forecastGap: null,
          pipelineCoverageRatio: null,
          pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
          missingCloseDateOpenCount: 0,
          missingWonDateCount: 0,
          missingCurrencyCount: 0,
          canManageTargets: true,
          canViewAllOwners: true,
          generatedAt: activeYear === '2027' ? '2027-01-01T00:05:00Z' : '2026-12-31T15:55:00Z',
        }
      }
      return {
        periodType: 'QUARTER',
        periodKey: activeQuarter,
        targetPeriodType: 'QUARTER',
        targetPeriodKey: activeQuarter,
        startDate: activeQuarter === '2026-Q4' ? '2026-10-01' : '2026-07-01',
        endDate: activeQuarter === '2026-Q4' ? '2026-12-31' : '2026-09-30',
        timezone: 'Asia/Shanghai',
        currency: 'CNY',
        availableCurrencies: ['CNY'],
        excludedOtherCurrencyCount: 0,
        targetAmount: activeQuarter === '2026-Q3' ? 800_000 : null,
        targetSource: activeQuarter === '2026-Q3' ? 'TEAM_CONFIGURED' : 'UNSET',
        wonAmount: 0,
        commitAmount: 0,
        bestCaseAmount: 0,
        openPipelineAmount: 0,
        weightedPipelineAmount: 0,
        lostAmount: 0,
        actualAttainmentRate: null,
        forecastAttainmentRate: null,
        remainingTargetGap: null,
        forecastGap: null,
        pipelineCoverageRatio: null,
        pipelineCoverageFormula: '未关闭有效管道总金额 / 剩余实际目标缺口',
        missingCloseDateOpenCount: 0,
        missingWonDateCount: 0,
        missingCurrencyCount: 0,
        canManageTargets: true,
        canViewAllOwners: true,
        generatedAt: activeQuarter === '2026-Q4' ? '2026-10-01T00:05:00Z' : '2026-09-30T15:55:00Z',
      }
    })
    vi.mocked(getSalesTargets).mockImplementation(async (params) => {
      if (params.periodType === 'QUARTER' && params.periodKey === '2026-Q3') {
        return [
          {
            id: 't-q3',
            scopeType: 'TEAM',
            ownerMemberId: null,
            ownerName: null,
            periodType: 'QUARTER',
            periodKey: '2026-Q3',
            periodStart: '2026-07-01',
            periodEnd: '2026-09-30',
            targetAmount: 800_000,
            currency: 'CNY',
            updatedAt: '2026-09-01T00:00:00Z',
            version: 3,
          },
        ]
      }
      return []
    })

    renderPage()
    const user = userEvent.setup()

    // 1. 跨年（2026 -> 2027，未配置目标）：保留草稿 5000000，选择继续编辑原周期 2026 并保存至 2026
    await user.click(await screen.findByRole('button', { name: '本年度' }))
    await waitFor(() => expect(getForecastSummary).toHaveBeenCalledWith(expect.objectContaining({ periodType: 'YEAR' })))
    await user.click(screen.getByRole('button', { name: /设置目标/ }))
    expect(await screen.findByText(/周期：2026（Asia\/Shanghai）/)).toBeInTheDocument()
    const yearInput = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(yearInput).toHaveValue(null))
    await user.type(yearInput, '5000000')

    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    activeYear = '2027'
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })

    expect(await screen.findByText('企业当前周期已切换至 2027')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '继续编辑原周期 2026' }))
    expect(yearInput).toHaveValue(5000000)
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenCalledWith(expect.objectContaining({
        scopeType: 'TEAM',
        periodType: 'YEAR',
        periodKey: '2026',
        targetAmount: 5000000,
        version: null,
      }))
    })

    // 2. 跨季度（2026-Q3 已配置 800000 -> 2026-Q4 未配置）：未编辑时重连不自动切走，手动切换至 2026-Q4 后清空且提交至 2026-Q4
    await user.click(screen.getByRole('button', { name: '本季度' }))
    await waitFor(() => expect(getForecastSummary).toHaveBeenCalledWith(expect.objectContaining({ periodType: 'QUARTER' })))
    await user.click(screen.getByRole('button', { name: /设置目标/ }))
    expect(await screen.findByText(/周期：2026-Q3（Asia\/Shanghai）/)).toBeInTheDocument()
    const qInput = screen.getByPlaceholderText('例如 1000000')
    await waitFor(() => expect(qInput).toHaveValue(800000))

    act(() => {
      onlineManager.setOnline(false)
      window.dispatchEvent(new Event('offline'))
    })
    activeQuarter = '2026-Q4'
    act(() => {
      onlineManager.setOnline(true)
      window.dispatchEvent(new Event('online'))
    })

    expect(await screen.findByText('企业当前周期已切换至 2026-Q4')).toBeInTheDocument()
    expect(screen.getByText(/周期：2026-Q3（Asia\/Shanghai）/)).toBeInTheDocument()
    expect(qInput).toHaveValue(800000)

    await user.click(screen.getByRole('button', { name: '切换至新周期 2026-Q4' }))
    expect(await screen.findByText(/周期：2026-Q4（Asia\/Shanghai）/)).toBeInTheDocument()
    await waitFor(() => expect(qInput).toHaveValue(null))
    await user.type(qInput, '900000')
    await user.click(screen.getByRole('button', { name: '保存目标' }))
    await waitFor(() => {
      expect(upsertSalesTarget).toHaveBeenLastCalledWith(expect.objectContaining({
        scopeType: 'TEAM',
        periodType: 'QUARTER',
        periodKey: '2026-Q4',
        targetAmount: 900000,
        version: null,
      }))
    })
  })

  it('keeps guest mode on demo forecast without calling private APIs', () => {
    auth.guest = true
    renderPage()
    expect(screen.getByText('演示数据')).toBeInTheDocument()
    expect(getForecastSummary).not.toHaveBeenCalled()
  })
})
