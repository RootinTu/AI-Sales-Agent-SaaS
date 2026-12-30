import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type ChangeEvent, useEffect, useMemo, useRef, useState } from 'react'
import {
  deleteMcpConversation,
  getMcpConversations,
  getMcpMessages,
  isDesktopClient,
  resumeDesktopAgentRun,
  streamMcpChatMessage,
  streamMcpChatStep,
  type AssistantChatResponse,
  type AssistantMessage,
  type AssistantMode,
  type AssistantStorageMode,
  type AssistantStreamEvent,
  type AssistantToolTrace,
  type DesktopClientToolRequest,
  type SendMcpChatMessageInput,
} from '../../api/mcp-chat-api'
import { getAiModelStatus } from '../../api/ai-settings-api'
import { uploadFile, type UploadedFile } from '../../api/files-api'
import { useIsGuest } from '../../auth/use-auth'
import {
  emergencyStopDesktopControl,
  executeDesktopTool,
  getDesktopControlPolicy,
  listenDesktopEmergencyStop,
  setDesktopGuardStatus,
} from '../../desktop/desktop-control-bridge'
import {
  deleteLocalAgentConversation,
  getLocalAgentMessages,
  listLocalAgentConversations,
  saveLocalAgentTurn,
} from './agent-local-storage'

export interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  reasoningSummary?: string | null
  traces?: AssistantToolTrace[]
  attachments?: UploadedFile[]
  data?: Record<string, unknown>
  createdAt: string
  streaming?: boolean
  progress?: string
  progressSteps?: string[]
  thinkingLabel?: string
  error?: string
}

export interface ComposerAttachment {
  id: string
  file: File
  filename: string
  sizeBytes: number
  uploaded?: UploadedFile
}

export interface AssistantToolGuide {
  tool: string
  label: string
  say: string
  result: string
}

export type DesktopApprovalDecision = {
  action: 'approve' | 'trust_app' | 'reject' | 'expired'
  reason?: string
}

export interface PendingDesktopApproval {
  request: DesktopClientToolRequest
  preview: Record<string, unknown>
  targetLabel: string
  canTrustTarget: boolean
  resolve: (decision: DesktopApprovalDecision) => void
}

export function parseDesktopExpiresAtMs(expiresAt?: string | null): number | null {
  if (!expiresAt) return null
  const parsed = Date.parse(expiresAt)
  return Number.isNaN(parsed) ? null : parsed
}

export function isDesktopRequestExpired(expiresAt?: string | null, nowMs = Date.now()): boolean {
  const expiresMs = parseDesktopExpiresAtMs(expiresAt)
  return expiresMs !== null && nowMs >= expiresMs
}

interface UseAssistantSessionOptions {
  mode: AssistantMode
  welcomeMessage: ChatMessage
  guestDemoMessages: ChatMessage[]
  pendingProgressText: string
  selectedModel?: string
  usesIndependentChannel?: boolean
  storageMode?: AssistantStorageMode
  storageScope?: string
  readOnly?: boolean
}

/**
 * 管理双模式助手的会话列表、消息历史、附件和 SSE 流式调用状态。
 * 保持纯状态与回调输出（不向外返回 Ref），兼顾业务「轻辅助」与独立「自主 Agent」复用。
 */
export function useAssistantChatSession({
  mode,
  welcomeMessage,
  guestDemoMessages,
  pendingProgressText,
  selectedModel,
  usesIndependentChannel = false,
  storageMode = 'CLOUD',
  storageScope,
  readOnly = false,
}: UseAssistantSessionOptions) {
  const isGuest = useIsGuest()
  const queryClient = useQueryClient()
  const isLocalStorage = mode === 'AGENT' && storageMode === 'LOCAL'
  const [input, setInput] = useState('')
  const [focusSignal, setFocusSignal] = useState(0)
  const [activeConversationId, setActiveConversationId] = useState<string | undefined>()
  const [messages, setMessages] = useState<ChatMessage[]>(() => (isGuest ? guestDemoMessages : [welcomeMessage]))
  const [localVersion, setLocalVersion] = useState(0)
  const [useLocalMessages, setUseLocalMessages] = useState(true)
  const [attachments, setAttachments] = useState<ComposerAttachment[]>([])
  const [attachmentError, setAttachmentError] = useState('')
  const [uploadingAttachments, setUploadingAttachments] = useState(false)
  const [pendingDesktopApproval, setPendingDesktopApproval] = useState<PendingDesktopApproval | null>(null)
  const pendingId = useRef('')
  const pendingUserMessage = useRef<ChatMessage | null>(null)
  const pendingConversationId = useRef<string | undefined>(undefined)
  const busy = useRef(false)
  const streamController = useRef<AbortController | null>(null)

  const localConversations = useMemo(
    () => {
      void localVersion
      return isLocalStorage ? listLocalAgentConversations(storageScope) : []
    },
    [isLocalStorage, storageScope, localVersion],
  )

  const conversationsQuery = useQuery({
    queryKey: ['mcp-conversations', mode],
    queryFn: () => getMcpConversations(mode),
    enabled: !isGuest && !readOnly && !isLocalStorage,
  })

  const messagesQuery = useQuery({
    queryKey: ['mcp-messages', activeConversationId],
    queryFn: () => getMcpMessages(activeConversationId!),
    enabled: !isGuest && !readOnly && !isLocalStorage && Boolean(activeConversationId),
  })

  const modelQuery = useQuery({
    queryKey: storageScope ? ['ai-model-status', storageScope] : ['ai-model-status'],
    queryFn: getAiModelStatus,
    enabled: !isGuest && !readOnly,
  })

  const conversations = isLocalStorage
    ? (readOnly ? [] : localConversations)
    : (conversationsQuery.data?.content ?? [])
  const usesPersonalKey = Boolean(modelQuery.data?.configScope === 'PERSONAL' && modelQuery.data?.ready)
  const quotaUnavailable = !isGuest && !readOnly && !usesIndependentChannel && !usesPersonalKey && !modelQuery.isLoading && (
    modelQuery.data?.usage?.memberAllocatedTokens == null
    || (modelQuery.data.usage.memberRemainingTokens ?? 0) <= 0
  )
  const disabled = isGuest || readOnly || quotaUnavailable
  const activeConversation = conversations.find((conversation) => conversation.id === activeConversationId)

  const displayedMessages = useMemo(() => {
    if (isLocalStorage || useLocalMessages) return messages
    return (messagesQuery.data?.content ?? [])
      .filter((message) => message.role === 'user' || message.role === 'assistant')
      .map(toChatMessage)
  }, [isLocalStorage, useLocalMessages, messages, messagesQuery.data])
  const chatMessages = displayedMessages.filter((message) => message.id !== 'welcome')

  const chatMutation = useMutation({
    retry: false,
    mutationFn: async (request: SendMcpChatMessageInput): Promise<AssistantChatResponse> => {
      const handleStreamEvent = (event: AssistantStreamEvent) => {
        if (event.type === 'meta') {
          pendingConversationId.current = event.data.conversationId
          return
        }
        setMessages((current) => current.map((message) => {
          if (message.id !== pendingId.current) return message
          if (event.type === 'delta') return { ...message, content: message.content + event.data.text }
          if (event.type === 'progress') {
            const text = event.data.text.trim()
            const currentSteps = message.progressSteps ?? []
            const nextSteps = text && currentSteps[currentSteps.length - 1] !== text
              ? [...currentSteps, text].slice(-6)
              : currentSteps
            return { ...message, progress: text, progressSteps: nextSteps }
          }
          if (event.type === 'summary') return { ...message, reasoningSummary: event.data.text }
          if (event.type === 'tool') {
            return {
              ...message,
              traces: [
                ...(message.traces ?? []).filter((trace) => !(trace.name === event.data.name && trace.status === 'RUNNING')),
                event.data,
              ],
            }
          }
          if (event.type === 'error') return { ...message, error: event.data.message }
          return message
        }))
      }

      if (!request.desktopControl?.enabled) {
        return streamMcpChatMessage(request, handleStreamEvent, streamController.current?.signal)
      }

      let stepResult = await streamMcpChatStep(request, handleStreamEvent, streamController.current?.signal)
      if (stepResult.kind === 'done') {
        return stepResult.response
      }

      const desktopPolicy = await getDesktopControlPolicy()
      const trustedTargets = new Set<string>()
      let emergencyStopped = false
      const unlistenEmergency = await listenDesktopEmergencyStop(() => {
        emergencyStopped = true
        setPendingDesktopApproval((current) => {
          current?.resolve({ action: 'reject', reason: '用户已触发全局急停' })
          return null
        })
      })

      const pushTrace = (trace: AssistantToolTrace) => {
        handleStreamEvent({ type: 'tool', data: trace })
      }
      const pushProgress = (text: string) => {
        handleStreamEvent({ type: 'progress', data: { text } })
      }

      try {
        while (stepResult.kind === 'client_tool_request') {
          const req = stepResult.request
          const targetLabel = String(
            req.arguments.app ?? req.arguments.sourcePath ?? req.arguments.path ?? '本机桌面',
          )
          await setDesktopGuardStatus({
            active: true,
            app: targetLabel,
            step: req.step,
            maxSteps: req.maxSteps,
            message: req.thought || `正在执行 ${req.toolName}`,
          })

          if (emergencyStopped) {
            stepResult = await resumeDesktopAgentRun(
              req.runId,
              { callId: req.callId, status: 'ABORTED', summary: '用户已紧急停止本机操作', output: {} },
              handleStreamEvent,
              streamController.current?.signal,
            )
            continue
          }

          if (isDesktopRequestExpired(req.expiresAt)) {
            const expiredMessage = '本机操作请求已超时过期，已取消本机执行，请重新发起任务。'
            pushTrace({ name: req.toolName, status: 'FAILED', summary: expiredMessage })
            throw new Error(expiredMessage)
          }

          const targetKey = targetLabel.toLowerCase()
          const canTrustTarget = desktopPolicy.approvalMode === 'SESSION_APP' && Boolean(req.arguments.app)
          let approved = canTrustTarget && trustedTargets.has(targetKey)
          let execResult = await executeDesktopTool({
            runId: req.runId,
            callId: req.callId,
            toolName: req.toolName,
            arguments: req.arguments,
            approved,
            expiresAt: req.expiresAt,
          })

          if (execResult.status === 'NEED_APPROVAL') {
            pushProgress(`等待人工确认本机操作：${req.toolName}（${targetLabel}）`)
            const decision = await new Promise<DesktopApprovalDecision>((resolve) => {
              const expiresMs = parseDesktopExpiresAtMs(req.expiresAt)
              if (expiresMs !== null && Date.now() >= expiresMs) {
                resolve({ action: 'expired', reason: '等待人工确认已超过任务有效期' })
                return
              }
              let settled = false
              let expiryTimer: number | undefined
              const settle = (value: DesktopApprovalDecision) => {
                if (settled) return
                settled = true
                if (expiryTimer !== undefined) {
                  window.clearTimeout(expiryTimer)
                }
                resolve(value)
              }
              if (expiresMs !== null) {
                const remainingMs = Math.max(0, Math.min(expiresMs - Date.now(), 2_147_483_647))
                expiryTimer = window.setTimeout(() => {
                  setPendingDesktopApproval((current) => (current?.request.callId === req.callId ? null : current))
                  settle({ action: 'expired', reason: '等待人工确认已超过任务有效期' })
                }, remainingMs)
              }
              setPendingDesktopApproval({
                request: req,
                preview: execResult.approvalPreview ?? {},
                targetLabel,
                canTrustTarget,
                resolve: settle,
              })
            })
            setPendingDesktopApproval(null)

            if (emergencyStopped) {
              stepResult = await resumeDesktopAgentRun(
                req.runId,
                { callId: req.callId, status: 'ABORTED', summary: '用户已紧急停止本机操作', output: {} },
                handleStreamEvent,
                streamController.current?.signal,
              )
              continue
            }

            if (decision.action === 'expired' || isDesktopRequestExpired(req.expiresAt)) {
              const expiredMessage = '本机操作确认已超时过期，未执行本机操作，请重新发起任务。'
              pushTrace({ name: req.toolName, status: 'FAILED', summary: expiredMessage })
              throw new Error(expiredMessage)
            }

            if (decision.action === 'reject') {
              const rejectReason = decision.reason?.trim() || '用户在桌面审核弹窗中拒绝了该操作'
              pushTrace({ name: req.toolName, status: 'REJECTED', summary: rejectReason })
              stepResult = await resumeDesktopAgentRun(
                req.runId,
                { callId: req.callId, status: 'REJECTED', summary: rejectReason, output: { rejected: true } },
                handleStreamEvent,
                streamController.current?.signal,
              )
              continue
            }

            if (decision.action === 'trust_app' && canTrustTarget) {
              trustedTargets.add(targetKey)
            }
            approved = true
            execResult = await executeDesktopTool({
              runId: req.runId,
              callId: req.callId,
              toolName: req.toolName,
              arguments: req.arguments,
              approved: true,
              expiresAt: req.expiresAt,
            })
          }

          if (emergencyStopped) {
            stepResult = await resumeDesktopAgentRun(
              req.runId,
              { callId: req.callId, status: 'ABORTED', summary: '用户已紧急停止本机操作', output: {} },
              handleStreamEvent,
              streamController.current?.signal,
            )
            continue
          }

          const resumeStatus = execResult.status === 'SUCCEEDED' ? 'SUCCEEDED' : 'FAILED'
          pushTrace({ name: req.toolName, status: resumeStatus, summary: execResult.summary })
          pushProgress(`${execResult.summary}，正在继续云端规划…`)

          stepResult = await resumeDesktopAgentRun(
            req.runId,
            {
              callId: req.callId,
              status: resumeStatus,
              summary: execResult.summary,
              output: execResult.output,
              approvalMode: approved ? desktopPolicy.approvalMode : 'AUTO',
            },
            handleStreamEvent,
            streamController.current?.signal,
          )
        }
        return stepResult.response
      } finally {
        unlistenEmergency()
        setPendingDesktopApproval(null)
        await setDesktopGuardStatus({ active: false, message: '' }).catch(() => undefined)
      }
    },
    onSuccess: (response) => {
      setActiveConversationId(response.conversationId)
      setAttachments([])
      const finalAssistantMessage: ChatMessage = {
        id: response.messageId,
        role: 'assistant',
        content: response.content,
        reasoningSummary: response.reasoningSummary,
        traces: response.toolTraces,
        data: response.data,
        createdAt: response.createdAt,
      }
      setMessages((current) => current.map((message) => message.id !== pendingId.current ? message : {
        ...finalAssistantMessage,
        error: message.error,
      }))
      if (isLocalStorage && pendingUserMessage.current) {
        saveLocalAgentTurn(
          storageScope,
          response.conversationId,
          pendingUserMessage.current,
          finalAssistantMessage,
          isDesktopClient() ? 'DESKTOP' : 'WEB',
        )
        setLocalVersion((count) => count + 1)
      } else {
        void queryClient.invalidateQueries({ queryKey: ['mcp-conversations', mode] })
        void queryClient.invalidateQueries({ queryKey: ['mcp-messages', response.conversationId] })
      }
      void queryClient.invalidateQueries({ queryKey: ['agent-runs'] })
      void queryClient.invalidateQueries({ queryKey: ['approvals'] })
      void queryClient.invalidateQueries({ queryKey: ['follow-ups'] })
      void queryClient.invalidateQueries({ queryKey: ['customers'] })
      void queryClient.invalidateQueries({ queryKey: ['opportunities'] })
      void queryClient.invalidateQueries({ queryKey: ['ai-model-status'] })
    },
    onError: (error) => {
      setMessages((current) => current.map((message) => message.id !== pendingId.current ? message : {
        ...message,
        streaming: false,
        error: error instanceof Error ? error.message : '连接中断，请查看历史记录确认执行结果。',
      }))
      if (!isLocalStorage) {
        void queryClient.invalidateQueries({ queryKey: ['mcp-conversations', mode] })
      }
    },
    onSettled: () => {
      busy.current = false
      pendingUserMessage.current = null
      streamController.current = null
    },
  })

  useEffect(() => () => streamController.current?.abort(), [])

  function handleAttachmentChange(event: ChangeEvent<HTMLInputElement>) {
    const selectedFiles = Array.from(event.target.files ?? [])
    event.target.value = ''
    if (!selectedFiles.length || chatMutation.isPending || uploadingAttachments) return
    setAttachmentError('')
    if (attachments.length + selectedFiles.length > 5) {
      setAttachmentError('一次消息最多携带 5 个附件')
      return
    }
    const oversized = selectedFiles.find((file) => file.size > 10 * 1024 * 1024)
    if (oversized) {
      setAttachmentError(`${oversized.name} 超过 10MB，请压缩后再上传`)
      return
    }
    setAttachments((current) => [...current, ...selectedFiles.map((file) => ({
      id: crypto.randomUUID(),
      file,
      filename: file.name,
      sizeBytes: file.size,
    }))])
  }

  function removeAttachment(fileId: string) {
    if (chatMutation.isPending || uploadingAttachments) return
    setAttachments((current) => current.filter((file) => file.id !== fileId))
  }

  async function submit(message = input) {
    const content = message.trim()
    if (!content || busy.current || disabled || uploadingAttachments) return
    busy.current = true
    setAttachmentError('')
    setUploadingAttachments(true)
    let submittedAttachments: UploadedFile[]
    try {
      submittedAttachments = await Promise.all(attachments.map((attachment) => (
        attachment.uploaded ?? uploadFile(attachment.file)
      )))
      setAttachments((current) => current.map((attachment, index) => ({
        ...attachment,
        uploaded: submittedAttachments[index] ?? attachment.uploaded,
      })))
    } catch (error) {
      setAttachmentError(error instanceof Error ? error.message : '附件上传失败，请重试')
      busy.current = false
      setUploadingAttachments(false)
      return
    }
    setUploadingAttachments(false)
    streamController.current = new AbortController()
    pendingId.current = crypto.randomUUID()
    setUseLocalMessages(true)
    const initialThinking = buildInitialThinkingChain(mode, content, pendingProgressText)
    const userMessage: ChatMessage = {
      id: crypto.randomUUID(),
      role: 'user',
      content,
      attachments: submittedAttachments,
      createdAt: new Date().toISOString(),
    }
    pendingUserMessage.current = userMessage
    const localHistory = isLocalStorage
      ? displayedMessages
        .filter((item) => item.id !== 'welcome' && item.content.trim())
        .slice(-12)
        .map((item) => ({
          role: item.role,
          content: item.content.slice(0, 3500),
        }))
      : undefined
    setMessages([...displayedMessages, userMessage, {
      id: pendingId.current,
      role: 'assistant',
      content: '',
      streaming: true,
      thinkingLabel: initialThinking.title,
      progress: initialThinking.steps[initialThinking.steps.length - 1],
      progressSteps: initialThinking.steps,
      data: { assistantMode: mode, storageMode: isLocalStorage ? 'LOCAL' : 'CLOUD' },
      createdAt: new Date().toISOString(),
    }])
    setInput('')
    setAttachmentError('')
    let desktopControl: SendMcpChatMessageInput['desktopControl']
    if (mode === 'AGENT' && isDesktopClient()) {
      const policy = await getDesktopControlPolicy().catch(() => null)
      if (policy?.enabled) {
        desktopControl = {
          enabled: true,
          platform: 'windows',
          visionEnabled: policy.visionEnabled,
          allowedApps: policy.allowedApps,
          allowedDirectories: policy.allowedDirectories,
        }
      }
    }
    chatMutation.mutate({
      conversationId: activeConversationId ?? pendingConversationId.current,
      message: content,
      attachmentIds: submittedAttachments.map((file) => file.id),
      mode,
      model: selectedModel || undefined,
      storageMode: isLocalStorage ? 'LOCAL' : 'CLOUD',
      history: localHistory,
      desktopControl,
    })
  }

  function approveDesktopAction(trustTarget = false) {
    setPendingDesktopApproval((current) => {
      if (current) {
        if (isDesktopRequestExpired(current.request.expiresAt)) {
          current.resolve({ action: 'expired', reason: '等待人工确认已超过任务有效期' })
        } else {
          current.resolve({ action: trustTarget ? 'trust_app' : 'approve' })
        }
      }
      return null
    })
  }

  function rejectDesktopAction(reason?: string) {
    setPendingDesktopApproval((current) => {
      current?.resolve({ action: 'reject', reason })
      return null
    })
  }

  function abortDesktopExecution() {
    void emergencyStopDesktopControl()
  }

  function applyToolTemplate(template: string) {
    if (chatMutation.isPending || readOnly) return
    setInput(template)
    setFocusSignal((count) => count + 1)
  }

  function startNewConversation() {
    if (readOnly) return
    setActiveConversationId(undefined)
    setUseLocalMessages(true)
    pendingConversationId.current = undefined
    setMessages([welcomeMessage])
    setInput('')
    setAttachments([])
    setAttachmentError('')
  }

  function selectConversation(conversationId: string) {
    if (readOnly) return
    setActiveConversationId(conversationId)
    if (isLocalStorage) {
      setUseLocalMessages(true)
      const stored = getLocalAgentMessages(storageScope, conversationId)
      setMessages(stored.length > 0 ? stored : [welcomeMessage])
    } else {
      setUseLocalMessages(false)
    }
  }

  async function deleteConversation(conversationId: string) {
    if (chatMutation.isPending || readOnly) return
    if (isLocalStorage) {
      deleteLocalAgentConversation(storageScope, conversationId)
      setLocalVersion((count) => count + 1)
    } else {
      await deleteMcpConversation(conversationId)
      await queryClient.invalidateQueries({ queryKey: ['mcp-conversations', mode] })
    }
    if (activeConversationId === conversationId) {
      startNewConversation()
    }
  }

  const readableStatus = isGuest
    ? '演示会话'
    : chatMutation.isPending
      ? '正在执行'
      : activeConversation
        ? (isLocalStorage ? '仅存本地' : '历史已保存')
        : (isLocalStorage ? '新建本地会话' : '新会话')

  return {
    isGuest,
    input,
    setInput,
    focusSignal,
    activeConversationId,
    conversationsQuery,
    messagesQuery,
    modelQuery,
    conversations,
    quotaUnavailable,
    disabled,
    chatMessages,
    isPending: chatMutation.isPending,
    attachments,
    attachmentError,
    uploadingAttachments,
    pendingDesktopApproval,
    approveDesktopAction,
    rejectDesktopAction,
    abortDesktopExecution,
    readableStatus,
    handleAttachmentChange,
    removeAttachment,
    submit,
    applyToolTemplate,
    startNewConversation,
    selectConversation,
    deleteConversation,
  }
}

export type AssistantChatSession = ReturnType<typeof useAssistantChatSession>

function toChatMessage(message: AssistantMessage): ChatMessage {
  return {
    id: message.id,
    role: message.role === 'user' ? 'user' : 'assistant',
    content: message.content,
    reasoningSummary: message.reasoningSummary,
    traces: message.toolTraces,
    attachments: dataAttachments(message.data),
    data: message.data,
    createdAt: message.createdAt,
  }
}

export function buildInitialThinkingChain(
  mode: AssistantMode,
  prompt: string,
  fallbackStep: string,
): { title: string; steps: string[] } {
  const text = prompt.trim()
  if (mode === 'AGENT') {
    if (/邮件|起草|发给|发送/.test(text)) {
      return {
        title: '自主 Agent 思考中',
        steps: ['加载多轮会话记忆与客户背景', '规划客户/报价与知识库检索，准备起草待审批邮件'],
      }
    }
    if (/商机|报价|客户|分析|跟进/.test(text)) {
      return {
        title: '自主 Agent 思考中',
        steps: ['读取上下文记忆并拆解跨模块目标', '规划多步 CRM 数据排查与自主执行路径'],
      }
    }
    return {
      title: '自主 Agent 思考中',
      steps: ['加载自主 Agent 记忆上下文', fallbackStep],
    }
  }
  if (/审批|批准/.test(text)) {
    return {
      title: '工作流处理中',
      steps: [fallbackStep, '解析审批指令并读取待审批记录'],
    }
  }
  if (/跟进|任务/.test(text)) {
    return {
      title: '工作流处理中',
      steps: [fallbackStep, '查询当前开放中的跟进任务'],
    }
  }
  if (/新增客户|导入聊天|发送方案|发送报价/.test(text)) {
    return {
      title: '工作流处理中',
      steps: [fallbackStep, '提取业务字段并校验客户档案'],
    }
  }
  if (/知识库|政策|折扣|打折|制度|流程|怎么|如何|什么|为什么/.test(text)) {
    return {
      title: '知识检索与问答中',
      steps: [fallbackStep, '理解问题语义并检索企业知识库'],
    }
  }
  return {
    title: '助手正在处理',
    steps: [fallbackStep],
  }
}

export function shouldShowStreamError(message: ChatMessage) {
  if (!message.error?.trim()) return false
  return !message.content.includes(message.error.trim())
}

export function formatTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value))
}

export function formatCompactNumber(value: number) {
  return new Intl.NumberFormat('zh-CN', { notation: 'compact', maximumFractionDigits: 1 }).format(value)
}

export function formatFileSize(value: number) {
  if (value >= 1024 * 1024) return `${(value / 1024 / 1024).toFixed(1)} MB`
  if (value >= 1024) return `${Math.ceil(value / 1024)} KB`
  return `${value} B`
}

function dataAttachments(data: Record<string, unknown> | null | undefined): UploadedFile[] {
  const value = data?.attachments
  if (!Array.isArray(value)) return []
  return value.flatMap((item) => {
    if (!item || typeof item !== 'object') return []
    const record = item as Record<string, unknown>
    const id = typeof record.id === 'string' ? record.id : ''
    const filename = typeof record.filename === 'string'
      ? record.filename
      : typeof record.name === 'string' ? record.name : ''
    if (!id || !filename) return []
    return [{
      id,
      customerId: typeof record.customerId === 'string' ? record.customerId : null,
      filename,
      contentType: typeof record.contentType === 'string' ? record.contentType : 'application/octet-stream',
      sizeBytes: typeof record.sizeBytes === 'number' ? record.sizeBytes : 0,
      sha256: typeof record.sha256 === 'string' ? record.sha256 : '',
      createdAt: typeof record.createdAt === 'string' ? record.createdAt : '',
    }]
  })
}
