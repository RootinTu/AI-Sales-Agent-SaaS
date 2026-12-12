import { getJson, requestJson } from './axios-client'

export interface PlatformOverview {
  totalTenants: number
  activeSvipTenants: number
  suspendedTenants: number
  expiringSoonTenants: number
  totalUsers: number
  totalAiTokens30d: number
  totalAiCalls30d: number
  activeLicenseCodes: number
}

export interface PlatformTenant {
  id: string
  slug: string
  name: string
  planCode: string
  planExpiresAt: string | null
  maxMembers: number
  status: string
  totalMembers: number
  activeMembers: number
  aiTokens30d: number
  aiCalls30d: number
  createdAt: string
  updatedAt: string
}

export interface PlatformPage<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface LicenseCodeItem {
  id: string
  code: string
  planCode: string
  durationDays: number
  maxMembers: number
  status: 'ACTIVE' | 'REDEEMED' | 'REVOKED'
  note: string | null
  redeemedOrganizationId: string | null
  redeemedOrganizationName: string | null
  redeemedByEmail: string | null
  redeemedAt: string | null
  expiresAt: string | null
  createdAt: string
}

export interface PlatformPlan {
  code: string
  name: string
  description: string
  monthlyPrice: number | string
  yearlyPrice: number | string
  defaultDurationDays: number
  defaultMaxMembers: number
  defaultAiTokenBudget: number
  agentModeEnabled: boolean
  customerServiceEnabled: boolean
  sortOrder: number
  builtIn: boolean
  active: boolean
  tenantCount: number
  createdAt: string
  updatedAt: string
}

export interface PlatformPlanInput {
  code?: string
  name: string
  description: string
  monthlyPrice: number
  yearlyPrice: number
  defaultDurationDays: number
  defaultMaxMembers: number
  defaultAiTokenBudget: number
  agentModeEnabled: boolean
  customerServiceEnabled: boolean
  sortOrder: number
  active: boolean
}

export interface UpdateTenantSubscriptionInput {
  planCode?: string
  extendDays?: number
  planExpiresAt?: string | null
  permanent?: boolean
  maxMembers?: number
  status?: 'ACTIVE' | 'SUSPENDED'
}

export interface GenerateLicenseCodesInput {
  planCode: string
  durationDays: number
  maxMembers?: number
  count?: number
  codeValidDays?: number
  note?: string
}

export function getPlatformOverview() {
  return getJson<PlatformOverview>('/api/v1/platform/overview')
}

export function getPlatformPlans() {
  return getJson<PlatformPlan[]>('/api/v1/platform/plans')
}

export function createPlatformPlan(input: PlatformPlanInput) {
  return requestJson<PlatformPlan>('/api/v1/platform/plans', {
    method: 'POST',
    data: input,
  })
}

export function updatePlatformPlan(code: string, input: PlatformPlanInput) {
  return requestJson<PlatformPlan>(`/api/v1/platform/plans/${encodeURIComponent(code)}`, {
    method: 'PUT',
    data: input,
  })
}

export function deletePlatformPlan(code: string) {
  return requestJson<void>(`/api/v1/platform/plans/${encodeURIComponent(code)}`, {
    method: 'DELETE',
  })
}

export function getPlatformTenants(params: {
  keyword?: string
  planCode?: string
  status?: string
  page?: number
  size?: number
}) {
  const qs = new URLSearchParams({
    keyword: params.keyword ?? '',
    planCode: params.planCode ?? '',
    status: params.status ?? '',
    page: String(params.page ?? 0),
    size: String(params.size ?? 20),
  })
  return getJson<PlatformPage<PlatformTenant>>(`/api/v1/platform/tenants?${qs.toString()}`)
}

export function updatePlatformTenantSubscription(organizationId: string, input: UpdateTenantSubscriptionInput) {
  return requestJson<PlatformTenant>(`/api/v1/platform/tenants/${organizationId}/subscription`, {
    method: 'PATCH',
    data: input,
  })
}

export function getPlatformLicenseCodes(params: {
  status?: string
  keyword?: string
  page?: number
  size?: number
}) {
  const qs = new URLSearchParams({
    status: params.status ?? '',
    keyword: params.keyword ?? '',
    page: String(params.page ?? 0),
    size: String(params.size ?? 20),
  })
  return getJson<PlatformPage<LicenseCodeItem>>(`/api/v1/platform/license-codes?${qs.toString()}`)
}

export function generatePlatformLicenseCodes(input: GenerateLicenseCodesInput) {
  return requestJson<LicenseCodeItem[]>('/api/v1/platform/license-codes', {
    method: 'POST',
    data: input,
  })
}

export function revokePlatformLicenseCode(id: string) {
  return requestJson<void>(`/api/v1/platform/license-codes/${id}/revoke`, {
    method: 'POST',
  })
}
