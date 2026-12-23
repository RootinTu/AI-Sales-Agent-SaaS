import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AnalyticsPage } from './AnalyticsPage'
import {
  exportAnalyticsReport,
  getAnalyticsAgentUsage,
  getAnalyticsFunnel,
  getAnalyticsFunnelDetails,
  getAnalyticsOverview,
  getAnalyticsTrends,
} from '../api/analytics-api'
import { getCustomerOwners } from '../api/customers-api'

const auth = vi.hoisted(() => ({ guest: false, role: 'ADMIN' }))
vi.mock('../auth/use-auth', () => ({
  useIsGuest: () => auth.guest,
  useAuth: () => ({ role: auth.guest ? 'GUEST' : auth.role, memberId: 'member-1' }),
}))
vi.mock('../api/analytics-api', () => ({
  getAnalyticsOverview: vi.fn(),
  getAnalyticsTrends: vi.fn(),
  getAnalyticsFunnel: vi.fn(),
  getAnalyticsFunnelDetails: vi.fn(),
  getAnalyticsAgentUsage: vi.fn(),
  exportAnalyticsReport: vi.fn(),
}))
vi.mock('../api/customers-api', () => ({
  getCustomerOwners: vi.fn(),
}))

function renderPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <MemoryRouter>
      <QueryClientProvider client={client}>
        <AnalyticsPage />
      </QueryClientProvider>
    </MemoryRouter>,
  )
}

describe('AnalyticsPage', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    auth.guest = false
    auth.role = 'ADMIN'
    vi.mocked(getAnalyticsOverview).mockResolvedValue({
      preset: 'LAST_30_DAYS',
      startDate: '2026-11-23',
      endDate: '2026-12-22',
      timezone: 'Asia/Shanghai',
      canViewAllOwners: true,
      sales: {
        currency: 'CNY',
        availableCurrencies: ['CNY', 'USD'],
        excludedOtherCurrencyWonCount: 1,
        newLeadsCount: 15,
        newCustomersCount: 10,
        newOpportunitiesCount: 6,
        wonAmount: 280000,
        lostCount: 1,
        signedContractAmount: 240000,
        receivedAmount: 120000,
        overdueReceivableAmount: 30000,
      },
      aiUsage: {
        agentRunCount: 24,
        agentSucceededCount: 22,
        agentFailedCount: 2,
        agentSuccessRate: 91.7,
        toolCallCount: 55,
        approvalRequestedCount: 18,
        approvalApprovedCount: 14,
        approvalRejectedCount: 4,
        totalTokens: 96000,
        inputTokens: 70000,
        outputTokens: 26000,
        avgRunDurationMs: 2400,
      },
      outreach: {
        followUpCreatedCount: 30,
        followUpCompletedCount: 21,
        successfulOutreachCount: 12,
        repliedOutreachCount: 4,
        validReplyCount: 9,
        replyRate: 33.3,
        replyAttributionRule: '按外发队列归因，回复率恒在 0%–100%',
        suggestionAdoptionRate: 77.8,
      },
      efficiency: {
        modelCostAmount: null,
        costCurrency: null,
        costStatus: 'MULTI_CURRENCY',
        costByCurrency: [
          { currency: 'CNY', amount: 12.5, callCount: 10 },
          { currency: 'USD', amount: 1.8, callCount: 14 },
        ],
        avgCostPerAgentRun: null,
        avgCostPerOutreach: null,
        savedHours: null,
        savedHoursStatus: 'NOT_CONFIGURED',
        roi: null,
        roiStatus: 'NOT_CONFIGURED',
        explanation: '当前周期模型成本包含多种币种，为避免跨币种错误相加，请按币种分项查看。',
      },
      generatedAt: '2026-12-22T09:00:00Z',
    })
    vi.mocked(getAnalyticsTrends).mockResolvedValue([
      { date: '2026-12-21', outreachSentCount: 5, validReplyCount: 2, agentRunCount: 8, wonAmount: 100000 },
      { date: '2026-12-22', outreachSentCount: 7, validReplyCount: 2, agentRunCount: 16, wonAmount: 180000 },
    ])
    vi.mocked(getAnalyticsFunnel).mockResolvedValue({
      startDate: '2026-11-23',
      endDate: '2026-12-22',
      timezone: 'Asia/Shanghai',
      linkageRule: '基于去重 (agent_run, customer) 队列关联',
      excludedUnlinkedOutreachCount: 3,
      stages: [
        { code: 'IDENTIFIED', label: '识别销售机会', count: 40, stepConversionRate: 100, overallConversionRate: 100, drilldownPath: '/api/v1/analytics/funnel/details?stage=IDENTIFIED', description: '去重识别机会' },
        { code: 'SUGGESTED', label: '生成跟进建议', count: 18, stepConversionRate: 45, overallConversionRate: 45, drilldownPath: '/api/v1/analytics/funnel/details?stage=SUGGESTED', description: '关联动作建议' },
        { code: 'APPROVED', label: '人工审批通过', count: 14, stepConversionRate: 77.8, overallConversionRate: 35, drilldownPath: '/api/v1/analytics/funnel/details?stage=APPROVED', description: '已审批通过' },
        { code: 'SENT', label: '实际发送成功', count: 12, stepConversionRate: 85.7, overallConversionRate: 30, drilldownPath: '/api/v1/analytics/funnel/details?stage=SENT', description: '已成功发送邮件' },
        { code: 'REPLIED', label: '客户有效回复', count: 4, stepConversionRate: 33.3, overallConversionRate: 10, drilldownPath: '/api/v1/analytics/funnel/details?stage=REPLIED', description: '同线索客户回复' },
      ],
      generatedAt: '2026-12-22T09:00:00Z',
    })
    vi.mocked(getAnalyticsFunnelDetails).mockResolvedValue({
      content: [
        {
          runId: 'run-12345678',
          customerId: 'cust-1',
          customerName: '云岚科技',
          ownerMemberId: 'member-1',
          ownerName: '陈默',
          actionRequestId: 'act-1',
          actionType: 'SEND_EMAIL',
          approvalId: 'app-1',
          approvalStatus: 'APPROVED',
          approvedAt: '2026-12-21T10:00:00Z',
          mailMessageId: 'mail-1',
          mailSubject: '报价方案跟进',
          sentAt: '2026-12-21T10:05:00Z',
          repliedAt: null,
          occurredAt: '2026-12-21T10:05:00Z',
        },
      ],
      page: 0,
      size: 10,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(getAnalyticsAgentUsage).mockResolvedValue({
      startDate: '2026-11-23',
      endDate: '2026-12-22',
      timezone: 'Asia/Shanghai',
      summary: {
        agentRunCount: 24,
        agentSucceededCount: 22,
        agentFailedCount: 2,
        agentSuccessRate: 91.7,
        toolCallCount: 55,
        approvalRequestedCount: 18,
        approvalApprovedCount: 14,
        approvalRejectedCount: 4,
        totalTokens: 96000,
        inputTokens: 70000,
        outputTokens: 26000,
        avgRunDurationMs: 2400,
      },
      models: [{ provider: 'QWEN', model: 'qwen-plus', costCurrency: 'CNY', callCount: 24, totalTokens: 96000, avgLatencyMs: 1200, estimatedCost: 12.5 }],
      generatedAt: '2026-12-22T09:00:00Z',
    })
    vi.mocked(getCustomerOwners).mockResolvedValue([{ id: 'member-1', name: '陈默' }])
    vi.mocked(exportAnalyticsReport).mockResolvedValue('效果分析.xlsx')
  })

  afterEach(cleanup)

  it('shows multi-currency separation, honest efficiency, and real funnel drill-down preserving context', async () => {
    renderPage()
    expect((await screen.findAllByText('12 次')).length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByText('演示数据')).not.toBeInTheDocument()
    expect(screen.queryByText('46.8 小时')).not.toBeInTheDocument()
    expect(screen.queryByText('8.7x')).not.toBeInTheDocument()
    expect(screen.getByText(/另有 1 笔其他币种赢单未混算/)).toBeInTheDocument()
    expect(screen.getByText(/12.5000 CNY · 1.8000 USD/)).toBeInTheDocument()

    // 点击「人工审批通过」漏斗节点，展示同时间/负责人过滤下的真实 APPROVED 关联明细
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: /人工审批通过/ }))
    await waitFor(() => {
      expect(getAnalyticsFunnelDetails).toHaveBeenCalledWith(expect.objectContaining({
        stage: 'APPROVED',
        preset: 'LAST_30_DAYS',
      }))
    })
    expect(await screen.findByText('云岚科技')).toBeInTheDocument()
    expect(screen.getByText('APPROVED')).toBeInTheDocument()
  })

  it('shows API error without falling back to demo numbers', async () => {
    vi.mocked(getAnalyticsOverview).mockRejectedValueOnce(new Error('统计服务异常'))
    renderPage()
    expect(await screen.findByText('效果分析加载失败')).toBeInTheDocument()
    expect(screen.queryByText('46.8 小时')).not.toBeInTheDocument()
  })

  it('keeps guest mode clearly labeled as demo and disables export', () => {
    auth.guest = true
    renderPage()
    expect(screen.getByText('演示数据')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /导出报告/ })).toBeDisabled()
    expect(getAnalyticsOverview).not.toHaveBeenCalled()
  })

  it('renders strictly distinct monotonic Y-axis labels (2 / 1 / 0) when all trend counts are zero or one', async () => {
    vi.mocked(getAnalyticsTrends).mockResolvedValue([
      { date: '2026-12-21', outreachSentCount: 0, validReplyCount: 0, agentRunCount: 0, wonAmount: 0 },
      { date: '2026-12-22', outreachSentCount: 0, validReplyCount: 1, agentRunCount: 0, wonAmount: 0 },
    ])
    const { container } = renderPage()
    await screen.findByText('每日活动趋势')
    const readTicks = () => Array.from(container.querySelectorAll('.chart-y-labels span')).map((el) => el.textContent)
    await waitFor(() => {
      expect(readTicks()).toEqual(['2', '1', '0'])
    })

    // 切换到最大值为 1 的「有效回复」指标时，纵轴仍保持 2 / 1 / 0 不重复
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: '有效回复' }))
    await waitFor(() => {
      expect(readTicks()).toEqual(['2', '1', '0'])
    })
  })
})
