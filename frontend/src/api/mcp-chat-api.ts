import { apiClient, getJson, requestJson } from './axios-client'

export type AssistantMode = 'LIGHT' | 'AGENT'
export type AssistantStorageMode = 'LOCAL' | 'CLOUD'

export interface AssistantLocalHistoryMessage {
  role: 'user' | 'assistant'
  content: string
}

export interface AssistantToolTrace {
  name: string
  status: string
  summary: string
}

export interface AgentPendingWriteAction {
  id: string
  toolName: string
  title: string
  summary: string
  riskLevel: string
  preview: Record<string, unknown>
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'FAILED'
  resultSummary?: string | null
  createdAt?: string | null
  decidedAt?: string | null
  expiresAt?: string | null
}

export interface AssistantCapabilities {
  planCode: string
  svip: boolean
  desktopClient: boolean
  agentModeAvailable: boolean
  defaultMode: AssistantMode
  availableModes: AssistantMode[]
  unavailableReason: string | null
  agentCapabilities: string[]
  customerServiceAvailable?: boolean
  customerServiceUnavailableReason?: string | null
  desktopControlAvailable?: boolean
  desktopControlUnavailableReason?: string | null
}

export interface AssistantConversation {
  id: string
  title: string
  channel: string
  mode?: AssistantMode
  status: string
  lastMessageAt: string | null
  expiresAt?: string | null
  createdAt: string
  updatedAt: string
  storageMode?: AssistantStorageMode
}

export interface AssistantMessage {
  id: string
  conversationId: string
  role: 'user' | 'assistant' | 'system' | 'tool'
  content: string
  reasoningSummary: string | null
  toolTraces: AssistantToolTrace[]
  data: Record<string, unknown>
  createdAt: string
}

export interface AssistantChatResponse {
  conversationId: string
  messageId: string
  role: 'assistant'
  content: string
  reasoningSummary: string | null
  toolTraces: AssistantToolTrace[]
  data: Record<string, unknown>
  createdAt: string
}

export interface AssistantConversationPage {
  content: AssistantConversation[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface AssistantMessagePage {
  content: AssistantMessage[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface DesktopControlRequestContext {
  enabled: boolean
  platform?: string
  visionEnabled?: boolean
  allowedApps?: string[]
  allowedDirectories?: string[]
}

export interface DesktopClientToolRequest {
  runId: string
  callId: string
  conversationId: string
  step: number
  maxSteps: number
  toolName: string
  arguments: Record<string, unknown>
  riskLevel: 'LOW' | 'HIGH'
  thought: string
  expiresAt: string
}

export interface DesktopRunResumeInput {
  callId: string
  status: 'SUCCEEDED' | 'FAILED' | 'REJECTED' | 'ABORTED'
  summary?: string
  output?: Record<string, unknown>
  screenshotBase64?: string | null
  approvalMode?: string
}

export interface SendMcpChatMessageInput {
  conversationId?: string
  message: string
  attachmentIds?: string[]
  mode?: AssistantMode
  model?: string
  storageMode?: AssistantStorageMode
  history?: AssistantLocalHistoryMessage[]
  desktopControl?: DesktopControlRequestContext
}

export function isDesktopClient() {
  return typeof window !== 'undefined' && Boolean((window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__)
}

function clientHeaders() {
  return isDesktopClient() ? { 'X-Sales-Agent-Client': 'DESKTOP' } : undefined
}

export function getMcpCapabilities() {
  return getJson<AssistantCapabilities>('/api/v1/mcp/capabilities', {
    headers: clientHeaders(),
  })
}

export function getMcpConversations(mode: AssistantMode = 'LIGHT') {
  return getJson<AssistantConversationPage>(`/api/v1/mcp/conversations?mode=${mode}&page=0&size=30`)
}

export function deleteMcpConversation(conversationId: string) {
  return requestJson<void>(`/api/v1/mcp/conversations/${conversationId}`, {
    method: 'DELETE',
  })
}

export function getMcpMessages(conversationId: string) {
  return getJson<AssistantMessagePage>(`/api/v1/mcp/conversations/${conversationId}/messages?page=0&size=100`)
}

export function getAgentWriteAction(actionId: string) {
  return getJson<AgentPendingWriteAction>(`/api/v1/mcp/write-actions/${actionId}`)
}

export function approveAgentWriteAction(actionId: string) {
  return requestJson<AgentPendingWriteAction>(`/api/v1/mcp/write-actions/${actionId}/approve`, {
    method: 'POST',
  })
}

export function rejectAgentWriteAction(actionId: string) {
  return requestJson<AgentPendingWriteAction>(`/api/v1/mcp/write-actions/${actionId}/reject`, {
    method: 'POST',
  })
}

export function sendMcpChatMessage(input: SendMcpChatMessageInput) {
  const desktop = isDesktopClient()
  return requestJson<AssistantChatResponse>('/api/v1/mcp/chat', {
    method: 'POST',
    headers: desktop ? { 'X-Sales-Agent-Client': 'DESKTOP' } : undefined,
    data: {
      conversationId: input.conversationId,
      message: input.message,
      attachmentIds: input.attachmentIds,
      channel: desktop ? 'DESKTOP' : 'WEB',
      mode: input.mode ?? 'LIGHT',
      model: input.model || undefined,
      storageMode: input.storageMode,
      history: input.history,
    },
  })
}

export type AssistantStreamEvent =
  | { type: 'meta'; data: { conversationId: string } }
  | { type: 'progress' | 'summary' | 'delta'; data: { text: string } }
  | { type: 'tool'; data: AssistantToolTrace }
  | { type: 'client_tool_request'; data: DesktopClientToolRequest }
  | { type: 'result' | 'done'; data: AssistantChatResponse }
  | { type: 'error'; data: { message: string } }

export type AssistantStreamStepResult =
  | { kind: 'done'; response: AssistantChatResponse }
  | { kind: 'client_tool_request'; request: DesktopClientToolRequest }

async function consumeAssistantSseStream(
  url: string,
  payload: unknown,
  onEvent: (event: AssistantStreamEvent) => void,
  signal?: AbortSignal,
): Promise<AssistantStreamStepResult> {
  const controller = new AbortController()
  const abort = () => controller.abort()
  signal?.addEventListener('abort', abort, { once: true })
  if (signal?.aborted) controller.abort()
  const deadline = window.setTimeout(abort, 660_000)
  let reader: ReadableStreamDefaultReader<Uint8Array> | undefined
  try {
    const desktop = isDesktopClient()
    const response = await apiClient.post<ReadableStream<Uint8Array>>(url, payload, {
      responseType: 'stream',
      headers: {
        Accept: 'text/event-stream',
        ...(desktop ? { 'X-Sales-Agent-Client': 'DESKTOP' } : {}),
      },
      timeout: 0,
      signal: controller.signal,
    })
    if (!String(response.headers['content-type']).includes('text/event-stream') || !response.data?.getReader) {
      throw new Error('服务器未返回流式响应，请确认后端已更新。')
    }
    reader = response.data.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    let stepResult: AssistantStreamStepResult | undefined
    let streamError = ''
    while (!stepResult) {
      const { value, done } = await reader.read()
      buffer += decoder.decode(value, { stream: !done })
      let separator: RegExpExecArray | null
      while ((separator = /\r?\n\r?\n/.exec(buffer))) {
        const frame = buffer.slice(0, separator.index)
        buffer = buffer.slice(separator.index + separator[0].length)
        const lines = frame.split(/\r?\n/)
        const type = lines.find((line) => line.startsWith('event:'))?.slice(6).trim()
        const data = lines.filter((line) => line.startsWith('data:')).map((line) => line.slice(5).replace(/^ /, '')).join('\n')
        if (!type || type === 'ping' || !data) continue
        if (!['meta', 'progress', 'summary', 'delta', 'tool', 'client_tool_request', 'result', 'done', 'error'].includes(type)) continue
        const event = { type, data: JSON.parse(data) } as AssistantStreamEvent
        onEvent(event)
        if (event.type === 'error') streamError = event.data.message
        if (event.type === 'client_tool_request') {
          stepResult = { kind: 'client_tool_request', request: event.data }
          break
        }
        if (event.type === 'done') {
          stepResult = { kind: 'done', response: event.data }
          break
        }
      }
      if (buffer.length > 2_000_000) throw new Error('流式响应过大，请缩小请求范围。')
      if (done) break
    }
    if (!stepResult) throw new Error(streamError || '连接已中断，已收到的内容会保留。请查看会话和业务记录，避免重复执行。')
    return stepResult
  } finally {
    window.clearTimeout(deadline)
    signal?.removeEventListener('abort', abort)
    await reader?.cancel().catch(() => undefined)
    reader?.releaseLock()
  }
}

export function streamMcpChatStep(
  input: SendMcpChatMessageInput,
  onEvent: (event: AssistantStreamEvent) => void,
  signal?: AbortSignal,
): Promise<AssistantStreamStepResult> {
  const desktop = isDesktopClient()
  return consumeAssistantSseStream('/api/v1/mcp/chat/stream', {
    ...input,
    channel: desktop ? 'DESKTOP' : 'WEB',
    mode: input.mode ?? 'LIGHT',
  }, onEvent, signal)
}

export function resumeDesktopAgentRun(
  runId: string,
  input: DesktopRunResumeInput,
  onEvent: (event: AssistantStreamEvent) => void,
  signal?: AbortSignal,
): Promise<AssistantStreamStepResult> {
  return consumeAssistantSseStream(`/api/v1/mcp/desktop-runs/${runId}/resume`, input, onEvent, signal)
}

/** POST SSE 复用 Axios 鉴权/刷新；开始接收事件后绝不自动重放业务请求。 */
export async function streamMcpChatMessage(
  input: SendMcpChatMessageInput,
  onEvent: (event: AssistantStreamEvent) => void,
  signal?: AbortSignal,
): Promise<AssistantChatResponse> {
  const result = await streamMcpChatStep(input, onEvent, signal)
  if (result.kind === 'client_tool_request') {
    throw new Error('当前对话触发了本机桌面操作，请在桌面端自主 Agent 工作台中运行。')
  }
  return result.response
}
