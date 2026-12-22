import { getJson } from './axios-client'
import { downloadAuthenticatedFile } from './file-download'

export type AnalyticsRangePreset = 'TODAY' | 'LAST_7_DAYS' | 'LAST_30_DAYS' | 'THIS_MONTH' | 'THIS_QUARTER' | 'CUSTOM'
export type AnalyticsFunnelStageCode = 'IDENTIFIED' | 'SUGGESTED' | 'APPROVED' | 'SENT' | 'REPLIED'

export interface AnalyticsQuery {
  preset: AnalyticsRangePreset
  startDate?: string
  endDate?: string
  ownerId?: string
  currency?: string
}

export interface AnalyticsCurrencyCostItem {
  currency: string
  amount: number
  callCount: number
}

export interface AnalyticsOverview {
  preset: AnalyticsRangePreset
  startDate: string
  endDate: string
  timezone: string
  canViewAllOwners: boolean
  sales: {
    currency: string
    availableCurrencies: string[]
    excludedOtherCurrencyWonCount: number
    newLeadsCount: number
    newCustomersCount: number
    newOpportunitiesCount: number
    wonAmount: number
    lostCount: number
    signedContractAmount: number
    receivedAmount: number
    overdueReceivableAmount: number
  }
  aiUsage: {
    agentRunCount: number
    agentSucceededCount: number
    agentFailedCount: number
    agentSuccessRate: number | null
    toolCallCount: number
    approvalRequestedCount: number
    approvalApprovedCount: number
    approvalRejectedCount: number
    totalTokens: number
    inputTokens: number
    outputTokens: number
    avgRunDurationMs: number | null
  }
  outreach: {
    followUpCreatedCount: number
    followUpCompletedCount: number
    successfulOutreachCount: number
    repliedOutreachCount: number
    validReplyCount: number
    replyRate: number | null
    replyAttributionRule: string
    suggestionAdoptionRate: number | null
  }
  efficiency: {
    modelCostAmount: number | null
    costCurrency: string | null
    costStatus: 'MEASURED' | 'MULTI_CURRENCY' | 'UNAVAILABLE' | string
    costByCurrency: AnalyticsCurrencyCostItem[]
    avgCostPerAgentRun: number | null
    avgCostPerOutreach: number | null
    savedHours: number | null
    savedHoursStatus: 'RECORDED' | 'ESTIMATED' | 'UNAVAILABLE' | 'NOT_CONFIGURED' | string
    roi: number | null
    roiStatus: 'RECORDED' | 'ESTIMATED' | 'UNAVAILABLE' | 'NOT_CONFIGURED' | string
    explanation: string
  }
  generatedAt: string
}

export interface AnalyticsTrendPoint {
  date: string
  outreachSentCount: number
  validReplyCount: number
  agentRunCount: number
  wonAmount: number
}

export interface AnalyticsFunnelStage {
  code: AnalyticsFunnelStageCode | string
  label: string
  count: number
  stepConversionRate: number | null
  overallConversionRate: number | null
  drilldownPath: string
  description: string
}

export interface AnalyticsFunnel {
  startDate: string
  endDate: string
  timezone: string
  linkageRule: string
  excludedUnlinkedOutreachCount: number
  stages: AnalyticsFunnelStage[]
  generatedAt: string
}

export interface AnalyticsFunnelDetailItem {
  runId: string
  customerId: string
  customerName: string
  ownerMemberId: string | null
  ownerName: string
  actionRequestId: string | null
  actionType: string | null
  approvalId: string | null
  approvalStatus: string | null
  approvedAt: string | null
  mailMessageId: string | null
  mailSubject: string | null
  sentAt: string | null
  repliedAt: string | null
  occurredAt: string | null
}

export interface AnalyticsFunnelDetailPage {
  content: AnalyticsFunnelDetailItem[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface AnalyticsAgentUsage {
  startDate: string
  endDate: string
  timezone: string
  summary: AnalyticsOverview['aiUsage']
  models: Array<{
    provider: string
    model: string
    costCurrency: string | null
    callCount: number
    totalTokens: number
    avgLatencyMs: number | null
    estimatedCost: number | null
  }>
  generatedAt: string
}

function buildAnalyticsParams(query: AnalyticsQuery): URLSearchParams {
  const params = new URLSearchParams({ preset: query.preset })
  if (query.preset === 'CUSTOM') {
    if (query.startDate) params.set('startDate', query.startDate)
    if (query.endDate) params.set('endDate', query.endDate)
  }
  if (query.ownerId) params.set('ownerId', query.ownerId)
  if (query.currency) params.set('currency', query.currency)
  return params
}

export function getAnalyticsOverview(query: AnalyticsQuery) {
  return getJson<AnalyticsOverview>(`/api/v1/analytics/overview?${buildAnalyticsParams(query).toString()}`)
}

export function getAnalyticsTrends(query: AnalyticsQuery) {
  return getJson<AnalyticsTrendPoint[]>(`/api/v1/analytics/trends?${buildAnalyticsParams(query).toString()}`)
}

export function getAnalyticsFunnel(query: AnalyticsQuery) {
  return getJson<AnalyticsFunnel>(`/api/v1/analytics/funnel?${buildAnalyticsParams(query).toString()}`)
}

export function getAnalyticsFunnelDetails(
  query: AnalyticsQuery & { stage: AnalyticsFunnelStageCode | string; page?: number; size?: number },
) {
  const params = buildAnalyticsParams(query)
  params.set('stage', query.stage)
  params.set('page', String(query.page ?? 0))
  params.set('size', String(query.size ?? 20))
  return getJson<AnalyticsFunnelDetailPage>(`/api/v1/analytics/funnel/details?${params.toString()}`)
}

export function getAnalyticsAgentUsage(query: AnalyticsQuery) {
  return getJson<AnalyticsAgentUsage>(`/api/v1/analytics/agent-usage?${buildAnalyticsParams(query).toString()}`)
}

export function exportAnalyticsReport(query: AnalyticsQuery, format: 'xlsx' | 'csv' = 'xlsx') {
  const params = buildAnalyticsParams(query)
  params.set('format', format)
  return downloadAuthenticatedFile(`/api/v1/analytics/export?${params.toString()}`, `效果分析.${format}`)
}
