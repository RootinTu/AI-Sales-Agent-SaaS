import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ForecastPage } from './ForecastPage'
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
    vi.mocked(getCustomerOwners).mockResolvedValue([{ id: 'member-1', name: '陈默' }])
    vi.mocked(getSalesTargets).mockResolvedValue([])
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

  afterEach(cleanup)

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
      }))
    })
  })

  it('displays error and retry without falling back to mock data on API failure', async () => {
    vi.mocked(getForecastSummary).mockRejectedValueOnce(new Error('预测接口暂时不可用'))
    renderPage()
    expect(await screen.findByText('销售预测加载失败')).toBeInTheDocument()
    expect(screen.getByText('预测接口暂时不可用')).toBeInTheDocument()
    expect(screen.queryByText('演示数据')).not.toBeInTheDocument()
  })

  it('keeps guest mode on demo forecast without calling private APIs', () => {
    auth.guest = true
    renderPage()
    expect(screen.getByText('演示数据')).toBeInTheDocument()
    expect(getForecastSummary).not.toHaveBeenCalled()
  })
})
