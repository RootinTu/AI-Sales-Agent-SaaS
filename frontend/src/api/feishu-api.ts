import { getJson, requestJson } from './axios-client'
import { isDesktopClient } from './mcp-chat-api'

function clientHeaders() {
  return isDesktopClient() ? { 'X-Sales-Agent-Client': 'DESKTOP' } : undefined
}

export interface FeishuAccount {
  configured: boolean
  organizationId: string
  appId: string
  hasAppSecret: boolean
  hasVerificationToken: boolean
  hasEncryptKey: boolean
  apiBaseUrl: string
  botOpenId: string | null
  botName: string | null
  recommendedWebhookPath: string
  enabled: boolean
  lastEventAt: string | null
  lastError: string | null
  version: number
  updatedAt: string | null
}

export interface FeishuAccountSaveInput {
  appId: string
  appSecret?: string
  verificationToken?: string
  encryptKey?: string
  apiBaseUrl: string
  enabled: boolean
  version?: number
}

export interface FeishuAccountTestResult {
  ok: boolean
  botOpenId: string | null
  botName: string | null
  message: string
}

export interface FeishuConversation {
  id: string
  chatId: string
  chatType: 'P2P' | 'GROUP' | string
  displayName: string
  customerId: string | null
  customerName: string | null
  ownerMemberId: string | null
  ownerName: string | null
  status: 'UNMATCHED' | 'OPEN' | 'REPLIED' | string
  unreadCount: number
  lastInboundAt: string | null
  lastMessageAt: string
  lastMessagePreview: string | null
  createdAt: string
  updatedAt: string
}

export interface FeishuConversationPage {
  content: FeishuConversation[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface FeishuMessage {
  id: string
  conversationId: string
  feishuMessageId: string | null
  direction: 'INBOUND' | 'OUTBOUND'
  messageType: string
  bodyText: string
  attachmentName: string | null
  deliveryStatus: 'RECEIVED' | 'SENDING' | 'SENT' | 'FAILED' | string
  errorMessage: string | null
  interactionId: string | null
  senderMemberId: string | null
  senderMemberName: string | null
  senderOpenId: string | null
  senderDisplayName: string | null
  replyToFeishuMessageId: string | null
  occurredAt: string
  createdAt: string
}

export interface FeishuCreateLeadInput {
  company: string
  industry?: string
  contactName: string
  contactEmail?: string
  contactPhone?: string
  contactTitle?: string
  nextAction?: string
}

export interface FeishuAnalysis {
  summary: string
  sentiment: string
  intentLevel: string
  keySignals: string[]
  risks: string[]
  nextAction: string
  suggestedLanguage: string
  model: string
}

export interface FeishuDraftInput {
  targetLanguage: string
  extraInstruction?: string
  useKnowledgeBase: boolean
  replyToFeishuMessageId?: string | null
}

export interface FeishuDraftResult {
  draft: string
  language: string
  knowledgeSources: string[]
  model: string
}

export function getFeishuAccount() {
  return getJson<FeishuAccount>('/api/v1/feishu/account', { headers: clientHeaders() })
}

export function saveFeishuAccount(input: FeishuAccountSaveInput) {
  return requestJson<FeishuAccount>('/api/v1/feishu/account', {
    method: 'PUT',
    headers: clientHeaders(),
    data: input,
  })
}

export function testFeishuAccount() {
  return requestJson<FeishuAccountTestResult>('/api/v1/feishu/account/test', {
    method: 'POST',
    headers: clientHeaders(),
  })
}

export function getFeishuConversations(filter: string, query: string, page = 0, size = 30) {
  const params = new URLSearchParams({
    filter,
    page: String(page),
    size: String(size),
  })
  if (query.trim()) params.set('query', query.trim())
  return getJson<FeishuConversationPage>(`/api/v1/feishu/conversations?${params.toString()}`, {
    headers: clientHeaders(),
  })
}

export function getFeishuMessages(conversationId: string) {
  return getJson<FeishuMessage[]>(`/api/v1/feishu/conversations/${conversationId}/messages`, {
    headers: clientHeaders(),
  })
}

export function linkFeishuCustomer(conversationId: string, customerId: string) {
  return requestJson<FeishuConversation>(`/api/v1/feishu/conversations/${conversationId}/link`, {
    method: 'POST',
    headers: clientHeaders(),
    data: { customerId },
  })
}

export function createLeadFromFeishu(conversationId: string, input: FeishuCreateLeadInput) {
  return requestJson<FeishuConversation>(`/api/v1/feishu/conversations/${conversationId}/create-lead`, {
    method: 'POST',
    headers: clientHeaders(),
    data: input,
  })
}

export function analyzeFeishuConversation(conversationId: string) {
  return requestJson<FeishuAnalysis>(`/api/v1/feishu/conversations/${conversationId}/analyze`, {
    method: 'POST',
    headers: clientHeaders(),
  })
}

export function draftFeishuReply(conversationId: string, input: FeishuDraftInput) {
  return requestJson<FeishuDraftResult>(`/api/v1/feishu/conversations/${conversationId}/draft-reply`, {
    method: 'POST',
    headers: clientHeaders(),
    data: input,
  })
}

export function sendFeishuMessage(
  conversationId: string,
  text: string,
  replyToFeishuMessageId?: string | null,
) {
  return requestJson<FeishuMessage>(`/api/v1/feishu/conversations/${conversationId}/send`, {
    method: 'POST',
    headers: clientHeaders(),
    data: {
      text,
      ...(replyToFeishuMessageId ? { replyToFeishuMessageId } : {}),
    },
  })
}
