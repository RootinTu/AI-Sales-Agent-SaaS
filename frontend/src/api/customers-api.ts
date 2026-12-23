import { apiClient, getJson, requestJson } from './axios-client'
import { downloadAuthenticatedFile } from './file-download'

export type CustomerStage = 'LEAD' | 'QUALIFIED' | 'DISCOVERY' | 'DEMO' | 'PROPOSAL' | 'NEGOTIATION' | 'WON' | 'LOST'
export type CustomerStatus = 'ACTIVE' | 'ARCHIVED'
export type CustomerSource = 'MANUAL' | 'IMPORT' | 'CRM' | 'CHAT' | 'API'

export interface PrimaryContact {
  name: string | null
  email: string | null
  phone: string | null
}

export interface Customer {
  id: string
  name: string
  website: string | null
  industry: string | null
  employeeRange: string | null
  stage: CustomerStage
  status: CustomerStatus
  source: CustomerSource
  ownerMemberId: string | null
  ownerName: string | null
  score: number | null
  estimatedValue: number | null
  nextAction: string | null
  lastInteractionAt: string | null
  nextFollowUpAt: string | null
  primaryContact: PrimaryContact | null
  createdAt: string
  updatedAt: string
  version: number
}

export interface CustomerMetrics {
  total: number
  highIntent: number
  activeOpportunities: number
  averageScore: number
}

export interface OwnerOption {
  id: string
  name: string
}

export interface CustomerPage {
  content: Customer[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface CustomerUpsertInput {
  name: string
  website?: string | null
  industry?: string | null
  employeeRange?: string | null
  stage: CustomerStage
  status: CustomerStatus
  source: CustomerSource
  ownerMemberId?: string | null
  score?: number | null
  estimatedValue?: number | null
  nextAction?: string | null
  nextFollowUpAt?: string | null
  primaryContactName?: string | null
  primaryContactEmail?: string | null
  primaryContactPhone?: string | null
}

export interface CustomerQuery {
  query: string
  stage?: CustomerStage
  page: number
  size: number
}

export function getCustomers(filters: CustomerQuery) {
  const params = new URLSearchParams({
    query: filters.query,
    page: String(filters.page),
    size: String(filters.size),
    status: 'ACTIVE',
  })
  if (filters.stage) params.set('stage', filters.stage)
  return getJson<CustomerPage>(`/api/v1/customers?${params.toString()}`)
}

export function getCustomer(customerId: string) {
  return getJson<Customer>(`/api/v1/customers/${customerId}`)
}

export function getCustomerMetrics() {
  return getJson<CustomerMetrics>('/api/v1/customers/metrics')
}

export function getCustomerOwners() {
  return getJson<OwnerOption[]>('/api/v1/customers/owners')
}

export function createCustomer(input: CustomerUpsertInput) {
  return requestJson<Customer>('/api/v1/customers', {
    method: 'POST',
    data: input,
  })
}

export function updateCustomer(customerId: string, input: CustomerUpsertInput) {
  return requestJson<Customer>(`/api/v1/customers/${customerId}`, {
    method: 'PUT',
    data: input,
  })
}

export function deleteCustomer(customerId: string, version: number) {
  return requestJson<void>(`/api/v1/customers/${customerId}?version=${version}`, { method: 'DELETE' })
}

export interface CustomerImportMatchedSummary {
  id: string
  name: string
  stage: string | null
  ownerName: string | null
  primaryContactEmail: string | null
  primaryContactPhone: string | null
  matchReason: string
}

export interface CustomerImportFieldDiff {
  field: string
  label: string
  beforeValue: string
  afterValue: string
}

export type CustomerImportDuplicateKind =
  | 'FILE_DUPLICATE'
  | 'SINGLE_EXACT_MATCH'
  | 'MULTI_EXACT_MATCH'
  | 'FUZZY_MATCH'

export interface CustomerImportPreviewRow {
  lineNumber: number
  status: 'VALID' | 'EXACT_DUPLICATE' | 'SUSPECTED_DUPLICATE' | 'ERROR' | string
  duplicateKind?: CustomerImportDuplicateKind | null
  customerName: string | null
  industry: string | null
  stage: string | null
  ownerName: string | null
  primaryContactName: string | null
  primaryContactEmail: string | null
  primaryContactPhone: string | null
  errorField: string | null
  errorReason: string | null
  matchedCustomers: CustomerImportMatchedSummary[]
  fieldDiffs?: CustomerImportFieldDiff[]
}

export interface CustomerImportPreviewRowPage {
  content: CustomerImportPreviewRow[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface CustomerImportPreview {
  jobId: string
  filename: string
  fileSha256: string
  status: string
  totalRows: number
  validRows: number
  exactDuplicateRows: number
  suspectedDuplicateRows: number
  errorRows: number
  previewLimit: number
  expiresAt: string
  rows: CustomerImportPreviewRow[]
}

export interface CustomerImportConfirmInput {
  jobId: string
  idempotencyKey?: string
  importSuspectedRowNumbers?: number[]
  updateExisting?: boolean
  updateRowNumbers?: number[]
}

export interface CustomerImportJob {
  jobId: string
  filename: string
  fileSha256: string
  status: string
  totalRows: number
  validRows: number
  exactDuplicateRows: number
  suspectedDuplicateRows: number
  errorRows: number
  importedCount: number
  updatedCount: number
  skippedCount: number
  failedCount: number
  message: string
  createdAt: string
  confirmedAt: string | null
  completedAt: string | null
  expiresAt: string
}

export function downloadCustomerImportTemplate(format: 'xlsx' | 'csv' = 'xlsx') {
  return downloadAuthenticatedFile(`/api/v1/customers/import/template?format=${format}`, `客户导入模板.${format}`)
}

export async function previewCustomerImport(
  file: File,
  options: { signal?: AbortSignal } = {},
): Promise<CustomerImportPreview> {
  const formData = new FormData()
  formData.append('file', file)
  const response = await apiClient.post<CustomerImportPreview>('/api/v1/customers/import/preview', formData, {
    headers: { 'Content-Type': undefined },
    signal: options.signal,
  })
  return response.data
}

export function confirmCustomerImport(input: CustomerImportConfirmInput) {
  return requestJson<CustomerImportJob>('/api/v1/customers/import/confirm', {
    method: 'POST',
    data: input,
  })
}

export function getCustomerImportJob(jobId: string) {
  return getJson<CustomerImportJob>(`/api/v1/customers/import/${jobId}`)
}

export function listCustomerImportRows(
  jobId: string,
  options: { status?: string; page?: number; size?: number; signal?: AbortSignal } = {},
) {
  const params = new URLSearchParams({
    status: options.status ?? 'ALL',
    page: String(options.page ?? 0),
    size: String(options.size ?? 50),
  })
  return getJson<CustomerImportPreviewRowPage>(`/api/v1/customers/import/${jobId}/rows?${params.toString()}`, {
    signal: options.signal,
  })
}

export function downloadCustomerImportErrors(jobId: string, format: 'xlsx' | 'csv' = 'xlsx') {
  return downloadAuthenticatedFile(`/api/v1/customers/import/${jobId}/errors?format=${format}`, `客户导入错误明细.${format}`)
}

export function exportCustomers(filters: { query?: string; stage?: CustomerStage; status?: CustomerStatus }, format: 'xlsx' | 'csv' = 'xlsx') {
  const params = new URLSearchParams({ format })
  if (filters.query) params.set('query', filters.query)
  if (filters.stage) params.set('stage', filters.stage)
  if (filters.status) params.set('status', filters.status)
  return downloadAuthenticatedFile(`/api/v1/customers/export?${params.toString()}`, `客户列表.${format}`)
}
