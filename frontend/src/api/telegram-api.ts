import { getJson, requestJson } from './axios-client'
import { isDesktopClient } from './mcp-chat-api'

function clientHeaders() {
  return isDesktopClient() ? { 'X-Sales-Agent-Client': 'DESKTOP' } : undefined
}

export interface TelegramAccount {
  configured: boolean
  organizationId: string
  hasBotToken: boolean
  botId: string | null
  botUsername: string | null
  botDisplayName: string | null
  botLink: string | null
  apiBaseUrl: string
  webhookUrl: string | null
  recommendedWebhookPath: string
  welcomeMessage: string | null
  enabled: boolean
  pollingEnabled: boolean
  lastUpdateId: number
  lastSyncAt: string | null
  lastError: string | null
  version: number
  updatedAt: string | null
}

export interface TelegramAccountSaveInput {
  botToken?: string
  apiBaseUrl: string
  welcomeMessage?: string
  enabled: boolean
  pollingEnabled: boolean
  version?: number
}

export interface TelegramAccountTestResult {
  ok: boolean
  botId: string | null
  botUsername: string | null
  botDisplayName: string | null
  botLink: string | null
  message: string
}

export interface TelegramSyncResult {
  imported: number
  lastUpdateId: number
  message: string
}

export interface TelegramConversation {
  id: string
  chatId: string
  chatType: string
  username: string | null
  displayName: string
  languageCode: string | null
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

export interface TelegramConversationPage {
  content: TelegramConversation[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface TelegramMessage {
  id: string
  conversationId: string
  telegramMessageId: number | null
  direction: 'INBOUND' | 'OUTBOUND'
  messageType: string
  bodyText: string
  attachmentName: string | null
  deliveryStatus: 'RECEIVED' | 'SENDING' | 'SENT' | 'FAILED' | string
  errorMessage: string | null
  interactionId: string | null
  senderMemberId: string | null
  senderMemberName: string | null
  senderDisplayName?: string | null
  senderUsername?: string | null
  replyToTelegramMessageId?: number | null
  occurredAt: string
  createdAt: string
}

export interface TelegramCreateLeadInput {
  company: string
  industry?: string
  contactName: string
  contactEmail?: string
  contactPhone?: string
  contactTitle?: string
  nextAction?: string
}

export interface TelegramAnalysis {
  summary: string
  sentiment: string
  intentLevel: string
  keySignals: string[]
  risks: string[]
  nextAction: string
  suggestedLanguage: string
  model: string
}

export interface TelegramDraftInput {
  targetLanguage: string
  extraInstruction?: string
  useKnowledgeBase: boolean
  replyToTelegramMessageId?: number | null
}

export interface TelegramDraftResult {
  draft: string
  language: string
  knowledgeSources: string[]
  model: string
}

export function getTelegramAccount() {
  return getJson<TelegramAccount>('/api/v1/telegram/account', { headers: clientHeaders() })
}

export function saveTelegramAccount(input: TelegramAccountSaveInput) {
  return requestJson<TelegramAccount>('/api/v1/telegram/account', {
    method: 'PUT',
    headers: clientHeaders(),
    data: input,
  })
}

export function testTelegramAccount() {
  return requestJson<TelegramAccountTestResult>('/api/v1/telegram/account/test', {
    method: 'POST',
    headers: clientHeaders(),
  })
}

export function bindTelegramWebhook(webhookUrl: string) {
  return requestJson<TelegramAccount>('/api/v1/telegram/account/webhook', {
    method: 'POST',
    headers: clientHeaders(),
    data: { webhookUrl },
  })
}

export function unbindTelegramWebhook() {
  return requestJson<TelegramAccount>('/api/v1/telegram/account/webhook', {
    method: 'DELETE',
    headers: clientHeaders(),
  })
}

export function syncTelegramUpdates() {
  return requestJson<TelegramSyncResult>('/api/v1/telegram/sync', {
    method: 'POST',
    headers: clientHeaders(),
  })
}

export function getTelegramConversations(filter: string, query: string, page = 0, size = 30) {
  const params = new URLSearchParams({
    filter,
    page: String(page),
    size: String(size),
  })
  if (query.trim()) params.set('query', query.trim())
  return getJson<TelegramConversationPage>(`/api/v1/telegram/conversations?${params.toString()}`, {
    headers: clientHeaders(),
  })
}

export function getTelegramMessages(conversationId: string) {
  return getJson<TelegramMessage[]>(`/api/v1/telegram/conversations/${conversationId}/messages`, {
    headers: clientHeaders(),
  })
}

export function linkTelegramCustomer(conversationId: string, customerId: string) {
  return requestJson<TelegramConversation>(`/api/v1/telegram/conversations/${conversationId}/link`, {
    method: 'POST',
    headers: clientHeaders(),
    data: { customerId },
  })
}

export function createLeadFromTelegram(conversationId: string, input: TelegramCreateLeadInput) {
  return requestJson<TelegramConversation>(`/api/v1/telegram/conversations/${conversationId}/create-lead`, {
    method: 'POST',
    headers: clientHeaders(),
    data: input,
  })
}

export function analyzeTelegramConversation(conversationId: string) {
  return requestJson<TelegramAnalysis>(`/api/v1/telegram/conversations/${conversationId}/analyze`, {
    method: 'POST',
    headers: clientHeaders(),
  })
}

export function draftTelegramReply(conversationId: string, input: TelegramDraftInput) {
  return requestJson<TelegramDraftResult>(`/api/v1/telegram/conversations/${conversationId}/draft-reply`, {
    method: 'POST',
    headers: clientHeaders(),
    data: input,
  })
}

export function sendTelegramMessage(
  conversationId: string,
  text: string,
  replyToTelegramMessageId?: number | null,
) {
  return requestJson<TelegramMessage>(`/api/v1/telegram/conversations/${conversationId}/send`, {
    method: 'POST',
    headers: clientHeaders(),
    data: {
      text,
      ...(replyToTelegramMessageId != null ? { replyToTelegramMessageId } : {}),
    },
  })
}
