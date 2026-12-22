import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  getMcpConversations,
  getMcpMessages,
  isDesktopClient,
  resumeDesktopAgentRun,
  streamMcpChatStep,
} from '../../api/mcp-chat-api'
import { getAiModelStatus } from '../../api/ai-settings-api'
import {
  executeDesktopTool,
  getDesktopControlPolicy,
  listenDesktopEmergencyStop,
  setDesktopGuardStatus,
} from '../../desktop/desktop-control-bridge'
import { useAssistantChatSession } from './assistant-session'

vi.mock('../../auth/use-auth', () => ({
  useIsGuest: () => false,
}))

vi.mock('../../api/mcp-chat-api', () => ({
  isDesktopClient: vi.fn(() => true),
  getMcpConversations: vi.fn(),
  deleteMcpConversation: vi.fn(),
  getMcpMessages: vi.fn(),
  streamMcpChatMessage: vi.fn(),
  streamMcpChatStep: vi.fn(),
  resumeDesktopAgentRun: vi.fn(),
}))

vi.mock('../../api/ai-settings-api', () => ({
  getAiModelStatus: vi.fn(),
}))

vi.mock('../../api/files-api', () => ({
  uploadFile: vi.fn(),
}))

vi.mock('../../desktop/desktop-control-bridge', () => ({
  getDesktopControlPolicy: vi.fn(),
  executeDesktopTool: vi.fn(),
  emergencyStopDesktopControl: vi.fn(),
  setDesktopGuardStatus: vi.fn(),
  listenDesktopEmergencyStop: vi.fn(),
}))

function DesktopSessionHarness() {
  const session = useAssistantChatSession({
    mode: 'AGENT',
    welcomeMessage: {
      id: 'welcome',
      role: 'assistant',
      content: 'welcome',
      createdAt: '2026-12-22T00:00:00Z',
    },
    guestDemoMessages: [],
    pendingProgressText: 'planning',
    usesIndependentChannel: true,
    storageMode: 'CLOUD',
  })

  return (
    <div>
      <button type="button" onClick={() => void session.submit('填充本地 Word 报价单')}>
        发送
      </button>
      {session.pendingDesktopApproval ? (
        <div role="dialog" aria-label="desktop-approval">
          <span>{session.pendingDesktopApproval.request.toolName}</span>
          <button type="button" onClick={() => session.approveDesktopAction(false)}>
            批准本机执行
          </button>
        </div>
      ) : null}
      {session.chatMessages.map((msg) => (
        <div key={msg.id} data-testid={`msg-${msg.role}`}>
          <span>{msg.error ?? msg.content}</span>
        </div>
      ))}
    </div>
  )
}

function mountHarness() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  return render(
    <QueryClientProvider client={queryClient}>
      <DesktopSessionHarness />
    </QueryClientProvider>,
  )
}

describe('useAssistantChatSession desktop expiresAt guard', () => {
  beforeEach(() => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    vi.mocked(getMcpConversations).mockResolvedValue({
      content: [],
      page: 0,
      size: 30,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    })
    vi.mocked(getMcpMessages).mockResolvedValue({
      content: [],
      page: 0,
      size: 100,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    })
    vi.mocked(getAiModelStatus).mockResolvedValue({
      provider: 'QWEN',
      model: 'qwen-max',
      baseUrl: 'https://example.test',
      apiKeyConfigured: true,
      ready: true,
      status: 'READY',
    })
    vi.mocked(getDesktopControlPolicy).mockResolvedValue({
      enabled: true,
      allowedApps: ['EXCEL.EXE'],
      allowedDirectories: ['C:\\Sales'],
      approvalMode: 'STRICT',
      visionEnabled: false,
    })
    vi.mocked(setDesktopGuardStatus).mockResolvedValue(undefined)
    vi.mocked(listenDesktopEmergencyStop).mockResolvedValue(() => undefined)
    vi.mocked(executeDesktopTool).mockReset()
    vi.mocked(streamMcpChatStep).mockReset()
    vi.mocked(resumeDesktopAgentRun).mockReset()
  })

  afterEach(() => {
    cleanup()
    vi.restoreAllMocks()
  })

  it('收到已过期的 client_tool_request 时拒绝执行本机工具', async () => {
    vi.mocked(streamMcpChatStep).mockResolvedValue({
      kind: 'client_tool_request',
      request: {
        runId: 'run-expired-1',
        callId: 'call-expired-1',
        conversationId: 'conv-1',
        step: 1,
        maxSteps: 12,
        toolName: 'desktop.docx_fill_template',
        arguments: { sourcePath: 'C:\\Sales\\template.docx' },
        riskLevel: 'HIGH',
        thought: '填充文档',
        expiresAt: new Date(Date.now() - 5_000).toISOString(),
      },
    })

    mountHarness()
    await act(async () => {
      screen.getByRole('button', { name: '发送' }).click()
    })

    await waitFor(() => {
      expect(screen.getByTestId('msg-assistant')).toHaveTextContent('本机操作请求已超时过期')
    })
    expect(executeDesktopTool).not.toHaveBeenCalled()
    expect(resumeDesktopAgentRun).not.toHaveBeenCalled()
  })

  it('等待人工审批期间到达 expiresAt 自动失效并关闭弹窗，不执行本机操作', async () => {
    vi.mocked(streamMcpChatStep).mockResolvedValue({
      kind: 'client_tool_request',
      request: {
        runId: 'run-expire-wait-1',
        callId: 'call-expire-wait-1',
        conversationId: 'conv-1',
        step: 1,
        maxSteps: 12,
        toolName: 'desktop.docx_fill_template',
        arguments: { sourcePath: 'C:\\Sales\\template.docx' },
        riskLevel: 'HIGH',
        thought: '填充文档',
        expiresAt: new Date(Date.now() + 80).toISOString(),
      },
    })
    vi.mocked(executeDesktopTool).mockResolvedValueOnce({
      status: 'NEED_APPROVAL',
      summary: '等待人工确认',
      output: {},
      requiresApproval: true,
      approvalPreview: { detail: '填充 Word 模板' },
      openedPath: null,
      elapsedMs: 1,
      stateInvalidated: false,
    })

    mountHarness()
    await act(async () => {
      screen.getByRole('button', { name: '发送' }).click()
    })

    // 应先打开审批弹窗，随后在 expiresAt 到期后自动关闭并终止，绝不发起 approved: true 的本机执行
    await waitFor(() => {
      expect(screen.getByTestId('msg-assistant')).toHaveTextContent('本机操作确认已超时过期')
    }, { timeout: 2_000 })
    expect(screen.queryByRole('dialog', { name: 'desktop-approval' })).not.toBeInTheDocument()
    expect(executeDesktopTool).toHaveBeenCalledTimes(1)
    expect(executeDesktopTool).not.toHaveBeenCalledWith(expect.objectContaining({ approved: true }))
    expect(resumeDesktopAgentRun).not.toHaveBeenCalled()
  })

  it('点击批准瞬间任务已过期时在执行前拦下，不触发 approved=true 本机操作', async () => {
    const baseNow = Date.now()
    const nowSpy = vi.spyOn(Date, 'now').mockReturnValue(baseNow)
    vi.mocked(streamMcpChatStep).mockResolvedValue({
      kind: 'client_tool_request',
      request: {
        runId: 'run-expire-click-1',
        callId: 'call-expire-click-1',
        conversationId: 'conv-1',
        step: 1,
        maxSteps: 12,
        toolName: 'desktop.click',
        arguments: { app: 'EXCEL.EXE', element_index: '3' },
        riskLevel: 'HIGH',
        thought: '点击单元格',
        expiresAt: new Date(baseNow + 60_000).toISOString(),
      },
    })
    vi.mocked(executeDesktopTool).mockResolvedValueOnce({
      status: 'NEED_APPROVAL',
      summary: '等待人工确认',
      output: {},
      requiresApproval: true,
      approvalPreview: { detail: '点击目标元素' },
      openedPath: null,
      elapsedMs: 1,
      stateInvalidated: false,
    })

    mountHarness()
    await act(async () => {
      screen.getByRole('button', { name: '发送' }).click()
    })

    const approveBtn = await screen.findByRole('button', { name: '批准本机执行' })
    // 模拟用户长时间未操作，点击批准时系统时间已超过 expiresAt
    nowSpy.mockReturnValue(baseNow + 65_000)
    await act(async () => {
      approveBtn.click()
    })

    await waitFor(() => {
      expect(screen.getByTestId('msg-assistant')).toHaveTextContent('本机操作确认已超时过期')
    })
    expect(executeDesktopTool).toHaveBeenCalledTimes(1)
    expect(executeDesktopTool).not.toHaveBeenCalledWith(expect.objectContaining({ approved: true }))
    expect(resumeDesktopAgentRun).not.toHaveBeenCalled()
  })
})
