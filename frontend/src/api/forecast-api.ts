import { getJson, requestJson } from './axios-client'
import { downloadAuthenticatedFile } from './file-download'

export type ForecastPeriodType = 'MONTH' | 'QUARTER' | 'YEAR' | 'CUSTOM'
export type ForecastBucket = 'ALL' | 'WON' | 'COMMIT' | 'BEST_CASE' | 'PIPELINE' | 'OPEN' | 'LOST'

export interface ForecastQuery {
  periodType: ForecastPeriodType
  periodKey?: string
  startDate?: string
  endDate?: string
  ownerId?: string
  currency?: string
}

export interface ForecastSummary {
  periodType: ForecastPeriodType
  periodKey: string
  targetPeriodType?: 'MONTH' | 'QUARTER' | 'YEAR'
  targetPeriodKey?: string
  startDate: string
  endDate: string
  timezone: string
  currency: string
  availableCurrencies: string[]
  excludedOtherCurrencyCount: number
  targetAmount: number | null
  targetSource: 'TEAM' | 'OWNER' | 'SUM_OWNERS' | 'UNSET' | string
  wonAmount: number
  commitAmount: number
  bestCaseAmount: number
  openPipelineAmount: number
  weightedPipelineAmount: number
  lostAmount: number
  actualAttainmentRate: number | null
  forecastAttainmentRate: number | null
  remainingTargetGap: number | null
  forecastGap: number | null
  pipelineCoverageRatio: number | null
  pipelineCoverageFormula: string
  missingCloseDateOpenCount: number
  missingWonDateCount: number
  missingCurrencyCount: number
  canManageTargets: boolean
  canViewAllOwners: boolean
  generatedAt: string
}

export interface ForecastOwnerRow {
  ownerMemberId: string | null
  ownerName: string
  targetAmount: number | null
  targetConfigured: boolean
  wonAmount: number
  commitAmount: number
  bestCaseAmount: number
  openPipelineAmount: number
  weightedPipelineAmount: number
  actualAttainmentRate: number | null
  forecastAttainmentRate: number | null
  remainingTargetGap: number | null
  forecastGap: number | null
  pipelineCoverageRatio: number | null
  opportunityCount: number
}

export interface ForecastOpportunityItem {
  id: string
  customerId: string
  company: string
  name: string
  ownerMemberId: string | null
  ownerName: string
  stage: string
  status: string
  forecastCategory: string
  amount: number
  currency: string
  probability: number
  weightedAmount: number
  expectedCloseDate: string | null
  closedAt: string | null
  nextStep: string | null
}

export interface ForecastOpportunityPage {
  content: ForecastOpportunityItem[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface SalesTarget {
  id: string
  scopeType: 'TEAM' | 'OWNER'
  ownerMemberId: string | null
  ownerName: string | null
  periodType: 'MONTH' | 'QUARTER' | 'YEAR'
  periodKey: string
  periodStart: string
  periodEnd: string
  targetAmount: number
  currency: string
  updatedAt: string
  version: number
}

export interface SalesTargetUpsertInput {
  scopeType: 'TEAM' | 'OWNER'
  ownerMemberId?: string | null
  periodType: 'MONTH' | 'QUARTER' | 'YEAR'
  periodKey: string
  targetAmount: number
  currency: string
  version?: number | null
}

function buildForecastParams(query: ForecastQuery): URLSearchParams {
  const params = new URLSearchParams({
    periodType: query.periodType,
  })
  if (query.periodKey) params.set('periodKey', query.periodKey)
  if (query.periodType === 'CUSTOM') {
    if (query.startDate) params.set('startDate', query.startDate)
    if (query.endDate) params.set('endDate', query.endDate)
  }
  if (query.ownerId) params.set('ownerId', query.ownerId)
  if (query.currency) params.set('currency', query.currency)
  return params
}

export function getForecastSummary(query: ForecastQuery) {
  return getJson<ForecastSummary>(`/api/v1/forecast/summary?${buildForecastParams(query).toString()}`)
}

export function getForecastOwners(query: ForecastQuery) {
  return getJson<ForecastOwnerRow[]>(`/api/v1/forecast/owners?${buildForecastParams(query).toString()}`)
}

export function getForecastOpportunities(
  query: ForecastQuery & { bucket?: ForecastBucket; page?: number; size?: number },
) {
  const params = buildForecastParams(query)
  if (query.bucket) params.set('bucket', query.bucket)
  params.set('page', String(query.page ?? 0))
  params.set('size', String(query.size ?? 20))
  return getJson<ForecastOpportunityPage>(`/api/v1/forecast/opportunities?${params.toString()}`)
}

export function getSalesTargets(params: { periodType: 'MONTH' | 'QUARTER' | 'YEAR'; periodKey?: string; currency?: string }) {
  const search = new URLSearchParams({ periodType: params.periodType })
  if (params.periodKey) search.set('periodKey', params.periodKey)
  if (params.currency) search.set('currency', params.currency)
  return getJson<SalesTarget[]>(`/api/v1/forecast/targets?${search.toString()}`)
}

export function upsertSalesTarget(input: SalesTargetUpsertInput) {
  return requestJson<SalesTarget>('/api/v1/forecast/targets', {
    method: 'PUT',
    data: input,
  })
}

export function exportForecastReport(
  query: ForecastQuery & { bucket?: ForecastBucket },
  format: 'xlsx' | 'csv' = 'xlsx',
) {
  const params = buildForecastParams(query)
  if (query.bucket) params.set('bucket', query.bucket)
  params.set('format', format)
  return downloadAuthenticatedFile(`/api/v1/forecast/export?${params.toString()}`, `销售预测.${format}`)
}
