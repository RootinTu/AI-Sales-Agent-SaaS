import { getJson, requestJson } from './axios-client'

export type WeComConnectionStatus = 'CONNECTED' | 'CONNECTING' | 'DISCONNECTED' | 'ERROR' | 'DISABLED'

export interface WeComImportLog {
  id: string
  memberName: string | null
  wecomUserId: string
  importType: 'LEAD' | 'KNOWLEDGE'
  filename: string
  status: 'PROCESSING' | 'SUCCEEDED' | 'FAILED'
  summary: string | null
  createdAt: string
}

export interface WeComBotConfig {
  botId: string
  secretConfigured: boolean
  wsUrl: string
  enabled: boolean
  autoImportLeads: boolean
  autoImportKnowledge: boolean
  defaultKnowledgeCategory: 'PRODUCT' | 'PRICING' | 'PLAYBOOK' | 'CASE_STUDY' | 'POLICY' | 'OTHER'
  defaultKnowledgeVisibility: 'TEAM' | 'PRIVATE'
  connectionStatus: WeComConnectionStatus
  lastConnectedAt: string | null
  lastMessageAt: string | null
  lastError: string | null
  version: number
  recentImports: WeComImportLog[]
}

export interface SaveWeComBotConfigInput {
  botId: string
  secret?: string
  wsUrl?: string
  enabled: boolean
  autoImportLeads: boolean
  autoImportKnowledge: boolean
  defaultKnowledgeCategory: WeComBotConfig['defaultKnowledgeCategory']
  defaultKnowledgeVisibility: WeComBotConfig['defaultKnowledgeVisibility']
  version: number
}

export function getWeComBotConfig() {
  return getJson<WeComBotConfig>('/api/v1/wecom/bot')
}

export function saveWeComBotConfig(input: SaveWeComBotConfigInput) {
  return requestJson<WeComBotConfig>('/api/v1/wecom/bot', {
    method: 'PUT',
    data: input,
  })
}

export function reconnectWeComBot() {
  return requestJson<WeComBotConfig>('/api/v1/wecom/bot/reconnect', {
    method: 'POST',
  })
}
