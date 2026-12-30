import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { getAgentRuns, getAgentRunSteps } from '../api/agent-runs-api'
import { calibrateAgentAfp, getAiModelStatus, syncAgentModels } from '../api/ai-settings-api'
import {
  approveAgentWriteAction,
  getAgentWriteAction,
  getMcpCapabilities,
  getMcpConversations,
  getMcpMessages,
  isDesktopClient,
  rejectAgentWriteAction,
  streamMcpChatMessage,
} from '../api/mcp-chat-api'
import { AgentWorkspacePage } from './AgentWorkspacePage'

const session = vi.hoisted(() => ({ role: 'OWNER', memberId: 'member-1', organizationId: 'org-1', platformAdmin: false }))
vi.mock('../auth/use-auth', () => ({
  useIsGuest: () => session.role === 'GUEST',
  useAuth: () => session,
}))

vi.mock('../api/mcp-chat-api', () => ({
  isDesktopClient: vi.fn(() => false),
  getMcpCapabilities: vi.fn(),
  getMcpConversations: vi.fn(),
  deleteMcpConversation: vi.fn(),
  getMcpMessages: vi.fn(),
  streamMcpChatMessage: vi.fn(),
  getAgentWriteAction: vi.fn(),
  approveAgentWriteAction: vi.fn(),
  rejectAgentWriteAction: vi.fn(),
}))

vi.mock('../api/ai-settings-api', () => ({
  getAiModelStatus: vi.fn(),
  calibrateAgentAfp: vi.fn(),
  syncAgentAfp: vi.fn(),
  syncAgentModels: vi.fn(),
}))

vi.mock('../api/agent-runs-api', () => ({
  getAgentRuns: vi.fn(),
  getAgentRunSteps: vi.fn(),
}))

function mountAgentWorkspace() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  return render(
    <MemoryRouter initialEntries={['/app/agent']}>
      <QueryClientProvider client={queryClient}>
        <Routes>
          <Route path="/app/agent" element={<AgentWorkspacePage />} />
          <Route path="/app/today" element={<div>返回全部业务成功</div>} />
        </Routes>
      </QueryClientProvider>
    </MemoryRouter>,
  )
}

describe('AgentWorkspacePage', () => {
  beforeEach(() => {
    Object.assign(session, { role: 'OWNER', memberId: 'member-1', organizationId: 'org-1', platformAdmin: false })
    vi.clearAllMocks()
    window.localStorage.clear()
    vi.mocked(getAgentWriteAction).mockReset()
    vi.mocked(approveAgentWriteAction).mockReset()
    vi.mocked(rejectAgentWriteAction).mockReset()
    vi.mocked(isDesktopClient).mockReturnValue(false)
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'STARTER',
      svip: false,
      desktopClient: false,
      agentModeAvailable: false,
      defaultMode: 'LIGHT',
      availableModes: ['LIGHT'],
      unavailableReason: '自主 Agent 独立空间仅开放给桌面客户端和企业 SVIP 用户',
      agentCapabilities: [],
    })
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
      model: 'qwen3.5-plus',
      baseUrl: 'https://example.test',
      apiKeyConfigured: true,
      ready: true,
      status: 'READY',
      usage: {
        inputTokens: 100,
        outputTokens: 50,
        cachedInputTokens: 0,
        totalTokens: 150,
        successfulCalls: 3,
        lastCalledAt: '2026-11-18T08:00:00Z',
        remainingTokens: null,
        remainingStatus: 'CHAT_API_DOES_NOT_RETURN_ACCOUNT_REMAINING',
        memberAllocatedTokens: 10_000,
        memberUsedTokens: 150,
        memberRemainingTokens: 9_850,
      },
    })
    vi.mocked(getAgentRuns).mockResolvedValue({
      content: [{
        id: 'run-1',
        name: '云岚科技自主分析',
        triggerType: 'MCP',
        status: 'COMPLETED',
        businessDate: '2026-11-18',
        scope: {},
        outputSummary: {},
        totalCandidates: 1,
        processedCount: 1,
        succeededCount: 1,
        skippedCount: 0,
        failedCount: 0,
        pendingApprovalCount: 1,
        errorMessage: null,
        queuedAt: '2026-11-18T08:00:00Z',
        startedAt: '2026-11-18T08:00:01Z',
        completedAt: '2026-11-18T08:00:03Z',
        createdAt: '2026-11-18T08:00:00Z',
      }],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(getAgentRunSteps).mockResolvedValue({
      content: [{
        id: 'step-1',
        customerId: 'customer-1',
        sequenceNo: 1,
        stepType: 'TOOL',
        name: '读取客户历史与报价',
        status: 'COMPLETED',
        inputSnapshot: {},
        outputSnapshot: {},
        errorMessage: null,
        startedAt: '2026-11-18T08:00:01Z',
        completedAt: '2026-11-18T08:00:02Z',
        durationMs: 320,
      }],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(streamMcpChatMessage).mockReset()
  })

  afterEach(() => {
    cleanup()
    vi.restoreAllMocks()
  })

  it('未开通 SVIP 的团队进入时以预览模式展示并禁用操作，可切回 CRM', async () => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    const user = userEvent.setup()
    mountAgentWorkspace()

    expect(await screen.findByText(/当前团队（STARTER）暂未开通「Agent模式」权限/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /新建 Agent 任务/ })).toBeDisabled()
    expect(screen.getByRole('button', { name: '选择 Agent 模型' })).toBeDisabled()
    expect(screen.getByPlaceholderText(/当前团队暂未开通 Agent 模式权限/)).toBeDisabled()
    expect(screen.getByRole('button', { name: /发送指令/ })).toBeDisabled()
    expect(getMcpConversations).not.toHaveBeenCalled()
    expect(getAiModelStatus).not.toHaveBeenCalled()

    await user.click(screen.getByRole('button', { name: '切回 CRM' }))
    expect(await screen.findByText('返回全部业务成功')).toBeInTheDocument()
  })

  it('切到未开通 Agent 的超管工作区后按需读取历史用量，仍禁止执行任务', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 30_000 } } })
    const page = () => <MemoryRouter><QueryClientProvider client={client}><AgentWorkspacePage /></QueryClientProvider></MemoryRouter>
    const user = userEvent.setup()
    vi.mocked(getMcpCapabilities).mockResolvedValueOnce({
      planCode: 'SVIP', svip: true, desktopClient: false, agentModeAvailable: true,
      defaultMode: 'LIGHT', availableModes: ['LIGHT', 'AGENT'], unavailableReason: null, agentCapabilities: [],
    })
    const view = render(page())
    await waitFor(() => expect(getAiModelStatus).toHaveBeenCalledTimes(1))
    const status = await vi.mocked(getAiModelStatus).mock.results[0].value
    const usage = { inputTokens: 123, outputTokens: 45, cachedInputTokens: 0, totalTokens: 168, successfulCalls: 7, lastCalledAt: null }
    vi.mocked(getAiModelStatus).mockResolvedValueOnce({
      ...status, usage: { ...status.usage, agent: {
        ...usage, totalEstimatedAfp: 3.25,
        models: [{ ...usage, provider: 'VOLCENGINE_ARK', model: '历史模型', estimatedAfp: 3.25 }],
      } },
    })
    Object.assign(session, { memberId: 'member-2', organizationId: 'org-2', platformAdmin: true })
    view.rerender(page())
    await waitFor(() => expect(getMcpCapabilities).toHaveBeenCalledTimes(2))
    expect(screen.getByRole('button', { name: /发送指令/ })).toBeDisabled()
    await user.click(screen.getByRole('button', { name: '通道与用量' }))
    expect(await screen.findByText('历史模型')).toBeInTheDocument()
    expect(screen.getByRole('cell', { name: '168' })).toBeInTheDocument()
    expect(screen.getByRole('cell', { name: '7' })).toBeInTheDocument()
    expect(screen.getByRole('cell', { name: /3\.25.*AFP/ })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '校准控制台 AFP' })).toBeDisabled()
  })

  it('预览工作区从顶部查看用量时区分请求失败和真实零用量', async () => {
    vi.mocked(getAiModelStatus).mockRejectedValueOnce(new Error('读取失败'))
    const user = userEvent.setup()
    mountAgentWorkspace()
    await user.click(screen.getByRole('button', { name: '查看自主 Agent 通道与用量' }))
    expect(await screen.findByText('Agent 用量读取失败，请稍后重试')).toBeInTheDocument()
    expect(screen.queryByText('Agent 累计 Token')).not.toBeInTheDocument()
  })

  it('游客打开用量看板不查询模型状态', async () => {
    session.role = 'GUEST'
    const user = userEvent.setup()
    mountAgentWorkspace()
    await user.click(screen.getByRole('button', { name: '通道与用量' }))
    expect(screen.getByText('登录后可查看 Agent 用量')).toBeInTheDocument()
    expect(getAiModelStatus).not.toHaveBeenCalled()
    expect(getMcpCapabilities).not.toHaveBeenCalled()
  })

  it('企业 SVIP 用户可在独立空间发送 AGENT 指令、切换子视图并返回 CRM', async () => {
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'SVIP',
      svip: true,
      desktopClient: false,
      agentModeAvailable: true,
      defaultMode: 'LIGHT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['多轮记忆', 'ReAct 多步推理'],
    })
    vi.mocked(streamMcpChatMessage).mockResolvedValue({
      conversationId: 'c2',
      messageId: 'm2',
      role: 'assistant',
      content: '已完成多步推理并起草邮件。',
      reasoningSummary: '自主 Agent 共执行 2 步工具推理',
      toolTraces: [{ name: 'assistant.agent.step', status: 'SUCCEEDED', summary: '第 1 步：查客户档案' }],
      data: { assistantMode: 'AGENT' },
      createdAt: '2026-11-18T08:00:00Z',
    })
    const user = userEvent.setup()
    mountAgentWorkspace()

    expect(await screen.findByText('企业 SVIP')).toBeInTheDocument()
    await user.type(screen.getByPlaceholderText(/Agent 模式：输入跨模块目标/), '查云岚科技报价并写邮件')
    await user.click(screen.getByRole('button', { name: /发送指令/ }))
    await waitFor(() => expect(streamMcpChatMessage).toHaveBeenCalledWith(
      expect.objectContaining({ mode: 'AGENT' }),
      expect.any(Function),
      expect.any(AbortSignal),
    ))
    expect(await screen.findByText('已完成多步推理并起草邮件。')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '运行历史与轨迹' }))
    expect(await screen.findByRole('heading', { name: '云岚科技自主分析' })).toBeInTheDocument()
    expect(await screen.findByText('读取客户历史与报价')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '工具与知识范围' }))
    expect(screen.getByText('企业知识库语义检索')).toBeInTheDocument()
    await user.click(screen.getAllByRole('button', { name: '填入示例指令到对话' })[0])
    expect(screen.getByPlaceholderText(/Agent 模式：输入跨模块目标/)).toHaveValue('查一下当前系统有哪些产品和逾期回款，顺便看看商业汇总指标。')

    await user.click(screen.getByRole('button', { name: '切回 CRM' }))
    expect(await screen.findByText('返回全部业务成功')).toBeInTheDocument()
  })

  it('SVIP 团队仅配置默认通道时以紧凑高度展示模型列表', async () => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'SVIP',
      svip: true,
      desktopClient: true,
      agentModeAvailable: true,
      defaultMode: 'LIGHT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['多轮记忆'],
    })
    const user = userEvent.setup()
    mountAgentWorkspace()

    expect(await screen.findByText('企业 SVIP')).toBeInTheDocument()
    expect(screen.getByPlaceholderText(/Agent 模式：输入跨模块目标/)).toBeInTheDocument()

    // 仅默认通道（单分类）时以紧凑高度展示模型列表
    await user.click(screen.getByRole('button', { name: '选择 Agent 模型' }))
    const singleCategoryMenu = screen.getByRole('dialog', { name: '可选 Agent 模型列表' })
    expect(singleCategoryMenu).toHaveClass('agent-model-menu-split', 'is-single-category')
  })

  it('支持左下角一键切换 Agent 模型、展示独立 Agent 用量，并可切换本地存储模式', async () => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'SVIP',
      svip: true,
      desktopClient: true,
      agentModeAvailable: true,
      defaultMode: 'LIGHT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['多轮记忆'],
    })
    vi.mocked(getAiModelStatus).mockResolvedValue({
      provider: 'QWEN',
      model: 'qwen4-max',
      embeddingModel: 'qwen3.7-text-embedding-flash',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      apiKeyConfigured: true,
      ready: true,
      status: 'READY',
      agent: {
        enabled: true,
        provider: 'VOLCENGINE_ARK',
        model: 'doubao-seed-2.1-pro',
        baseUrl: 'https://ark.cn-beijing.volces.com/api/plan/v3',
        apiKeyConfigured: true,
        ready: true,
        status: 'READY',
        availableModels: ['doubao-seed-2.0-mini', 'doubao-seed-2.1-lite', 'doubao-seed-2.1-pro', 'deepseek-v4-pro', 'kimi-k3.1-pro'],
      },
      usage: {
        inputTokens: 100,
        outputTokens: 50,
        cachedInputTokens: 0,
        totalTokens: 150,
        successfulCalls: 3,
        lastCalledAt: '2026-11-18T08:00:00Z',
        remainingTokens: null,
        remainingStatus: 'CHAT_API_DOES_NOT_RETURN_ACCOUNT_REMAINING',
        // 即便 MCP 免费对话额度为 0，Agent 独立通道也应正常可用
        memberAllocatedTokens: 0,
        memberUsedTokens: 0,
        memberRemainingTokens: 0,
        agent: {
          inputTokens: 1200,
          outputTokens: 800,
          cachedInputTokens: 0,
          totalTokens: 2000,
          successfulCalls: 6,
          lastCalledAt: '2026-11-18T09:00:00Z',
          totalEstimatedAfp: 0.5,
          last5HoursAfp: 0.5,
          last7DaysAfp: 0.5,
          last30DaysAfp: 0.5,
          fiveHourAfpLimit: 2000,
          weeklyAfpLimit: 7000,
          monthlyAfpLimit: 20000,
          models: [{
            provider: 'VOLCENGINE_ARK',
            model: 'doubao-seed-2.1-pro',
            inputTokens: 1200,
            outputTokens: 800,
            cachedInputTokens: 0,
            totalTokens: 2000,
            successfulCalls: 6,
            lastCalledAt: '2026-11-18T09:00:00Z',
            estimatedAfp: 0.5,
          }],
        },
      },
    })
    vi.mocked(streamMcpChatMessage).mockResolvedValue({
      conversationId: 'local-conv-1',
      messageId: 'local-msg-1',
      role: 'assistant',
      content: '已使用 deepseek-v4-pro 在本地会话完成分析。',
      reasoningSummary: '本地会话不写入服务器表',
      toolTraces: [],
      data: { assistantMode: 'AGENT', storageMode: 'LOCAL' },
      createdAt: '2026-11-18T09:05:00Z',
    })
    const user = userEvent.setup()
    mountAgentWorkspace()

    // 左侧栏不再堆叠 MCP Token 分配按钮，点击顶栏用量胶囊即可展开独立 Agent AFP 统计
    expect(screen.queryByRole('button', { name: 'Token 分配' })).not.toBeInTheDocument()
    const usagePill = await screen.findByRole('button', { name: '查看自主 Agent 通道与用量' })
    await user.click(usagePill)
    expect(await screen.findByLabelText('自主 Agent 用量统计')).toBeInTheDocument()
    expect(screen.getByText('独立通道已就绪')).toBeInTheDocument()
    expect(screen.getByLabelText('Agent 燃料值 AFP 估算')).toBeInTheDocument()
    vi.mocked(calibrateAgentAfp).mockResolvedValue({
      provider: 'QWEN',
      model: 'qwen4-max',
      embeddingModel: 'qwen3.7-text-embedding-flash',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      apiKeyConfigured: true,
      ready: true,
      status: 'READY',
      agent: {
        enabled: true,
        provider: 'VOLCENGINE_ARK',
        model: 'doubao-seed-2.1-pro',
        baseUrl: 'https://ark.cn-beijing.volces.com/api/plan/v3',
        apiKeyConfigured: true,
        ready: true,
        status: 'READY',
        availableModels: ['doubao-seed-2.0-mini', 'doubao-seed-2.1-lite', 'doubao-seed-2.1-pro', 'deepseek-v4-pro', 'kimi-k3.1-pro'],
      },
      usage: {
        inputTokens: 100,
        outputTokens: 50,
        cachedInputTokens: 0,
        totalTokens: 150,
        successfulCalls: 3,
        lastCalledAt: '2026-11-18T08:00:00Z',
        remainingTokens: null,
        remainingStatus: 'CHAT_API_DOES_NOT_RETURN_ACCOUNT_REMAINING',
        memberAllocatedTokens: 0,
        memberUsedTokens: 0,
        memberRemainingTokens: 0,
        agent: {
          inputTokens: 1200,
          outputTokens: 800,
          cachedInputTokens: 0,
          totalTokens: 2000,
          successfulCalls: 6,
          lastCalledAt: '2026-11-18T09:00:00Z',
          totalEstimatedAfp: 95,
          last5HoursAfp: 95,
          last7DaysAfp: 95,
          last30DaysAfp: 95,
          fiveHourAfpLimit: 2000,
          weeklyAfpLimit: 7000,
          monthlyAfpLimit: 20000,
          calibratedAt: '2026-11-18T09:10:00Z',
          models: [],
        },
      },
    })
    await user.click(screen.getByRole('button', { name: '查看完整看板' }))
    expect(await screen.findByRole('heading', { name: 'Agent 通道与燃料值（AFP）看板' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '校准控制台 AFP' }))
    const calInput = screen.getByLabelText('近 5 小时已用 AFP')
    await user.clear(calInput)
    await user.type(calInput, '95')
    await user.click(screen.getByRole('button', { name: '保存校准' }))
    await waitFor(() => expect(calibrateAgentAfp).toHaveBeenCalledWith(
      expect.objectContaining({ fiveHourUsedAfp: 95 }),
      expect.anything(),
    ))
    await user.click(screen.getByRole('button', { name: '回到自主对话' }))

    // 左下角一键选模型：左右分栏，左侧切换分类、右侧选择模型
    await user.click(screen.getByRole('button', { name: '选择 Agent 模型' }))
    const modelMenu = screen.getByRole('dialog', { name: '可选 Agent 模型列表' })
    expect(modelMenu).toHaveClass('agent-model-menu-split')
    expect(modelMenu).not.toHaveClass('is-single-category')
    const paneList = modelMenu.querySelector('.agent-model-pane-list') as HTMLDivElement
    expect(paneList).not.toBeNull()
    paneList.scrollTop = 120
    expect(screen.getByRole('tab', { name: /文本生成（极速）/ })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: /文本生成（标准）/ })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: /文本生成（进阶）/ })).toBeInTheDocument()
    await user.hover(screen.getByRole('tab', { name: /文本生成（极速）/ }))
    expect(screen.getByRole('option', { name: /doubao-seed-2\.0-mini/ })).toBeInTheDocument()
    expect(paneList.scrollTop).toBe(0)
    await user.click(screen.getByRole('tab', { name: /文本生成（进阶）/ }))
    await user.click(screen.getByRole('option', { name: /deepseek-v4-pro/ }))

    // 切换到「存本地」会话存储模式
    await user.click(screen.getByRole('button', { name: /存本地/ }))
    expect(screen.getByText(/仅存本机，不写入云端会话表/)).toBeInTheDocument()

    await user.type(screen.getByPlaceholderText(/Agent 模式：输入跨模块目标/), '帮我梳理本地草稿')
    await user.click(screen.getByRole('button', { name: /发送指令/ }))

    await waitFor(() => expect(streamMcpChatMessage).toHaveBeenCalledWith(
      expect.objectContaining({
        mode: 'AGENT',
        model: 'deepseek-v4-pro',
        storageMode: 'LOCAL',
      }),
      expect.any(Function),
      expect.any(AbortSignal),
    ))
    expect(await screen.findByText('已使用 deepseek-v4-pro 在本地会话完成分析。')).toBeInTheDocument()
    // 本地会话应立即出现在左侧会话列表中，并带删除按钮
    expect(await screen.findByRole('button', { name: /^帮我梳理本地草稿/ })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '删除会话 帮我梳理本地草稿' })).toBeInTheDocument()
  })

  it('模型与额度页支持一键从火山方舟控制面同步可用模型列表', async () => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'ENTERPRISE',
      svip: true,
      desktopClient: true,
      agentModeAvailable: true,
      defaultMode: 'AGENT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['多步规划与工具链编排'],
    })
    vi.mocked(getAiModelStatus).mockResolvedValue({
      provider: 'QWEN',
      model: 'qwen4-max',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      apiKeyConfigured: true,
      ready: true,
      status: 'READY',
      agent: {
        enabled: true,
        provider: 'VOLCENGINE_ARK',
        model: 'doubao-seed-2.1-pro',
        baseUrl: 'https://ark.cn-beijing.volces.com/api/plan/v3',
        apiKeyConfigured: true,
        ready: true,
        status: 'READY',
        availableModels: ['doubao-seed-2.1-pro'],
        controlPlaneCredentialsConfigured: true,
        modelsSyncedAt: null,
      },
    })
    vi.mocked(syncAgentModels).mockResolvedValue({
      provider: 'VOLCENGINE_ARK',
      source: 'VOLCENGINE_OPENAPI',
      syncedCount: 5,
      models: ['doubao-seed-2.1-pro', 'glm-5.4', 'doubao-seedream-5.0-lite', 'doubao-seedance-2.0-fast', 'doubao-embedding-vision'],
      syncedAt: '2026-12-01T06:00:00Z',
      status: {
        provider: 'QWEN',
        model: 'qwen4-max',
        baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
        apiKeyConfigured: true,
        ready: true,
        status: 'READY',
        agent: {
          enabled: true,
          provider: 'VOLCENGINE_ARK',
          model: 'doubao-seed-2.1-pro',
          baseUrl: 'https://ark.cn-beijing.volces.com/api/plan/v3',
          apiKeyConfigured: true,
          ready: true,
          status: 'READY',
          availableModels: ['doubao-seed-2.1-pro', 'glm-5.4', 'doubao-seedream-5.0-lite', 'doubao-seedance-2.0-fast', 'doubao-embedding-vision'],
          controlPlaneCredentialsConfigured: true,
          modelsSyncedAt: '2026-12-01T06:00:00Z',
          embeddingModel: 'doubao-embedding-vision',
        },
      },
    })

    const user = userEvent.setup()
    mountAgentWorkspace()

    await user.click(await screen.findByRole('button', { name: '通道与用量' }))
    await user.click(await screen.findByRole('button', { name: '同步模型列表' }))

    expect(syncAgentModels).toHaveBeenCalledTimes(1)
    expect(await screen.findByText('已从火山方舟控制面同步 5 个可用模型。')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /glm-5\.4/ })).toBeInTheDocument()
    // 多模态模型按类别分组并以只读徽章展示，不可误选为文本对话模型；默认豆包向量带「默认向量」标识
    expect(screen.getByText('图像生成与编辑')).toBeInTheDocument()
    expect(screen.getByText('视频生成')).toBeInTheDocument()
    expect(screen.getByText('向量与检索（Embedding）')).toBeInTheDocument()
    expect(screen.getByText('默认向量')).toBeInTheDocument()
    expect(screen.getByText('doubao-seedream-5.0-lite')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /doubao-seedream-5\.0-lite/ })).not.toBeInTheDocument()
  })

  it('当自主 Agent 提议写入操作时自动弹出人工审核弹窗并在确认后调用批准接口', async () => {
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'SVIP',
      svip: true,
      desktopClient: true,
      agentModeAvailable: true,
      defaultMode: 'AGENT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['全模块只读', '写入人工审核'],
    })
    const pendingAction = {
      id: 'write-act-1',
      toolName: 'opportunity.create',
      title: '创建商机：10kW 逆变器采购',
      summary: '拟为客户「云岚科技」创建商机，等待人工审核确认。',
      riskLevel: 'MEDIUM',
      preview: {
        操作类型: '批量新增产品目录',
        新增数量: '1 项',
        明细清单: [{ 产品名称: '10kW 逆变器采购', 计价单位: '台', 未税单价: '¥82000' }],
      },
      status: 'PENDING' as const,
      resultSummary: null,
      createdAt: new Date().toISOString(),
    }
    vi.mocked(getAgentWriteAction).mockResolvedValue(pendingAction)
    vi.mocked(approveAgentWriteAction).mockResolvedValue({
      ...pendingAction,
      status: 'APPROVED',
      resultSummary: '已为客户「云岚科技」创建商机「10kW 逆变器采购」（金额 82000）',
    })
    vi.mocked(rejectAgentWriteAction).mockResolvedValue({
      ...pendingAction,
      status: 'REJECTED',
      resultSummary: '用户已人工拒绝写入',
    })
    vi.mocked(streamMcpChatMessage).mockResolvedValue({
      conversationId: 'conv-write-1',
      messageId: 'msg-write-1',
      role: 'assistant',
      content: '已为您准备好写入操作「创建商机：10kW 逆变器采购」，等待人工审核确认。',
      reasoningSummary: '已拦截写入操作并生成人工审核确认单。',
      toolTraces: [{ name: 'opportunity.create', status: 'SUCCEEDED', summary: '已生成人工审核确认单' }],
      data: { assistantMode: 'AGENT', pendingWriteActions: [pendingAction] },
      createdAt: new Date().toISOString(),
    })

    const user = userEvent.setup()
    mountAgentWorkspace()

    expect(await screen.findByText('企业 SVIP')).toBeInTheDocument()
    await user.type(screen.getByPlaceholderText(/Agent 模式：输入跨模块目标/), '帮云岚科技新建 82000 元商机')
    await user.click(screen.getByRole('button', { name: /发送指令/ }))

    const dialog = await screen.findByRole('dialog', { name: '自主 Agent 写入操作人工审核' })
    expect(dialog).toBeInTheDocument()
    expect(dialog).toHaveTextContent('创建商机：10kW 逆变器采购')
    expect(dialog).toHaveTextContent('明细清单（共 1 条）')
    expect(dialog).toHaveTextContent('¥82000')

    const confirmButtons = screen.getAllByRole('button', { name: '确认并写入系统' })
    await user.click(confirmButtons[confirmButtons.length - 1])

    await waitFor(() => expect(approveAgentWriteAction).toHaveBeenCalledWith('write-act-1'))
    expect(await screen.findByText('已人工批准并写入')).toBeInTheDocument()
  })

  it('跨端打开包含旧 PENDING 快照的历史会话时，在全局 staleTime 下仍会校验服务端最新状态且不重复弹窗', async () => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'SVIP',
      svip: true,
      desktopClient: true,
      agentModeAvailable: true,
      defaultMode: 'AGENT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['全模块只读', '写入人工审核'],
    })
    const staleSnapshotAction = {
      id: 'write-act-history-1',
      toolName: 'product.batch_create',
      title: '批量新增产品（共 5 项）',
      summary: '拟向系统产品目录写入 5 项产品',
      riskLevel: 'HIGH',
      preview: { 操作类型: '批量新增产品目录', 新增数量: '5 项' },
      status: 'PENDING' as const,
      resultSummary: null,
      createdAt: new Date().toISOString(),
    }
    vi.mocked(getMcpConversations).mockResolvedValue({
      content: [{
        id: 'conv-history-write',
        title: '批量新增产品目录',
        channel: 'WEB',
        mode: 'AGENT',
        status: 'OPEN',
        lastMessageAt: new Date().toISOString(),
        expiresAt: null,
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
        storageMode: 'CLOUD',
      }],
      page: 0,
      size: 30,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(getMcpMessages).mockResolvedValue({
      content: [{
        id: 'msg-history-1',
        conversationId: 'conv-history-write',
        role: 'assistant',
        content: '已为您准备好写入操作「批量新增产品（共 5 项）」，但尚未修改系统数据。',
        reasoningSummary: null,
        toolTraces: [],
        data: { assistantMode: 'AGENT', pendingWriteActions: [staleSnapshotAction] },
        createdAt: new Date().toISOString(),
      }],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(getAgentWriteAction).mockResolvedValue({
      ...staleSnapshotAction,
      status: 'APPROVED',
      resultSummary: '已批量新增 5 项产品',
    })

    const user = userEvent.setup()
    const prodLikeQueryClient = new QueryClient({
      defaultOptions: {
        queries: { retry: false, staleTime: 30_000, refetchOnWindowFocus: false },
        mutations: { retry: false },
      },
    })
    render(
      <MemoryRouter initialEntries={['/app/agent']}>
        <QueryClientProvider client={prodLikeQueryClient}>
          <Routes>
            <Route path="/app/agent" element={<AgentWorkspacePage />} />
          </Routes>
        </QueryClientProvider>
      </MemoryRouter>,
    )

    await user.click(await screen.findByRole('button', { name: '展开或收起 Agent 会话' }))
    await user.click(await screen.findByText('批量新增产品目录'))

    await waitFor(() => expect(getAgentWriteAction).toHaveBeenCalledWith('write-act-history-1'))
    expect(await screen.findByText('已人工批准并写入')).toBeInTheDocument()
    expect(screen.getByText('已批量新增 5 项产品')).toBeInTheDocument()
    expect(screen.queryByRole('dialog', { name: '自主 Agent 写入操作人工审核' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '确认并写入系统' })).not.toBeInTheDocument()
  })

  it('InlineWriteAction 中 React Query 旧 PENDING 缓存不会覆盖服务器返回的终态', async () => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'SVIP',
      svip: true,
      desktopClient: true,
      agentModeAvailable: true,
      defaultMode: 'AGENT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['写入人工审核'],
    })
    const staleCachedPending = {
      id: 'write-act-cache-override-1',
      toolName: 'customer.create',
      title: '新建客户：星辰制造',
      summary: '拟新建客户档案',
      riskLevel: 'MEDIUM',
      preview: { 客户名称: '星辰制造' },
      status: 'PENDING' as const,
      resultSummary: null,
      createdAt: new Date().toISOString(),
    }
    const serverTerminalApproved = {
      ...staleCachedPending,
      status: 'APPROVED' as const,
      resultSummary: '已由其他终端批准并创建客户「星辰制造」',
    }
    vi.mocked(getMcpConversations).mockResolvedValue({
      content: [{
        id: 'conv-cache-override',
        title: '新建客户：星辰制造',
        channel: 'WEB',
        mode: 'AGENT',
        status: 'OPEN',
        lastMessageAt: new Date().toISOString(),
        expiresAt: null,
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
        storageMode: 'CLOUD',
      }],
      page: 0,
      size: 30,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(getMcpMessages).mockResolvedValue({
      content: [{
        id: 'msg-cache-override-1',
        conversationId: 'conv-cache-override',
        role: 'assistant',
        content: '写入任务状态已更新。',
        reasoningSummary: null,
        toolTraces: [],
        data: { assistantMode: 'AGENT', pendingWriteActions: [serverTerminalApproved] },
        createdAt: new Date().toISOString(),
      }],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })

    const user = userEvent.setup()
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 60_000 }, mutations: { retry: false } },
    })
    // 预先写入旧的 PENDING 缓存，验证不会覆盖服务端回填的 APPROVED 终态
    queryClient.setQueryData(['agent-write-action', staleCachedPending.id], staleCachedPending)

    render(
      <MemoryRouter initialEntries={['/app/agent']}>
        <QueryClientProvider client={queryClient}>
          <Routes>
            <Route path="/app/agent" element={<AgentWorkspacePage />} />
          </Routes>
        </QueryClientProvider>
      </MemoryRouter>,
    )

    await user.click(await screen.findByRole('button', { name: '展开或收起 Agent 会话' }))
    await user.click(await screen.findByText('新建客户：星辰制造'))

    expect(await screen.findByText('已人工批准并写入')).toBeInTheDocument()
    expect(screen.getByText('已由其他终端批准并创建客户「星辰制造」')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /确认并写入系统/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog', { name: '自主 Agent 写入操作人工审核' })).not.toBeInTheDocument()
    expect(getAgentWriteAction).not.toHaveBeenCalled()
  })

  it('InlineWriteAction 在旧 PENDING 缓存重新核验期间禁用按钮，并在核验失败时展示错误与重试按钮', async () => {
    vi.mocked(isDesktopClient).mockReturnValue(true)
    vi.mocked(getMcpCapabilities).mockResolvedValue({
      planCode: 'SVIP',
      svip: true,
      desktopClient: true,
      agentModeAvailable: true,
      defaultMode: 'AGENT',
      availableModes: ['LIGHT', 'AGENT'],
      unavailableReason: null,
      agentCapabilities: ['写入人工审核'],
    })
    const cachedPending = {
      id: 'write-act-verify-err-1',
      toolName: 'quote.create',
      title: '创建报价单：智能阀门',
      summary: '拟生成报价单',
      riskLevel: 'HIGH',
      preview: { 金额: '¥99000' },
      status: 'PENDING' as const,
      resultSummary: null,
      createdAt: new Date().toISOString(),
    }
    vi.mocked(getMcpConversations).mockResolvedValue({
      content: [{
        id: 'conv-verify-err',
        title: '创建报价单',
        channel: 'WEB',
        mode: 'AGENT',
        status: 'OPEN',
        lastMessageAt: new Date().toISOString(),
        expiresAt: null,
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
        storageMode: 'CLOUD',
      }],
      page: 0,
      size: 30,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(getMcpMessages).mockResolvedValue({
      content: [{
        id: 'msg-verify-err-1',
        conversationId: 'conv-verify-err',
        role: 'assistant',
        content: '等待核验报价写入状态。',
        reasoningSummary: null,
        toolTraces: [],
        data: { assistantMode: 'AGENT', pendingWriteActions: [cachedPending] },
        createdAt: new Date().toISOString(),
      }],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })

    let rejectVerify!: (err: Error) => void
    vi.mocked(getAgentWriteAction).mockImplementationOnce(
      () => new Promise((_, reject) => {
        rejectVerify = reject
      }),
    )

    const user = userEvent.setup()
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 60_000 }, mutations: { retry: false } },
    })
    queryClient.setQueryData(['agent-write-action', cachedPending.id], cachedPending)

    render(
      <MemoryRouter initialEntries={['/app/agent']}>
        <QueryClientProvider client={queryClient}>
          <Routes>
            <Route path="/app/agent" element={<AgentWorkspacePage />} />
          </Routes>
        </QueryClientProvider>
      </MemoryRouter>,
    )

    await user.click(await screen.findByRole('button', { name: '展开或收起 Agent 会话' }))
    await user.click(await screen.findByText('创建报价单'))

    // 重新核验进行中：即使命中旧缓存，操作按钮仍禁用且不自动弹窗
    const verifyingBtn = await screen.findByRole('button', { name: /核验状态中/ })
    expect(verifyingBtn).toBeDisabled()
    expect(screen.getByRole('button', { name: /拒绝写入/ })).toBeDisabled()
    expect(screen.queryByRole('dialog', { name: '自主 Agent 写入操作人工审核' })).not.toBeInTheDocument()

    // 核验失败：展示错误告警、禁用审批按钮、提供重新核验入口，且不自动弹窗
    rejectVerify(new Error('服务端状态核验超时'))
    expect(await screen.findByRole('alert')).toHaveTextContent('状态核验失败：服务端状态核验超时')
    expect(screen.getByRole('button', { name: /确认并写入系统/ })).toBeDisabled()
    expect(screen.getByRole('button', { name: /拒绝写入/ })).toBeDisabled()
    expect(screen.queryByRole('dialog', { name: '自主 Agent 写入操作人工审核' })).not.toBeInTheDocument()

    // 点击重新核验，返回终态后正确收敛
    vi.mocked(getAgentWriteAction).mockResolvedValueOnce({
      ...cachedPending,
      status: 'REJECTED',
      resultSummary: '已由审批人拒绝',
    })
    await user.click(screen.getByRole('button', { name: '重新核验状态' }))
    expect(await screen.findByText('已人工拒绝写入')).toBeInTheDocument()
    expect(screen.getByText('已由审批人拒绝')).toBeInTheDocument()
  })
})
