import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { SettingsPage } from './SettingsPage'
import * as mcpChatApi from '../api/mcp-chat-api'
import { fetchRequestJson, fetchRequestMethod, fetchRequestUrl } from '../test/fetch-request'
vi.mock('../auth/use-auth', () => ({ useAuth: () => ({ role: 'OWNER' }), useIsGuest: () => false }))
vi.mock('../api/mcp-chat-api', () => ({
  isDesktopClient: () => false,
  getMcpCapabilities: vi.fn(async () => ({
    planCode: 'SVIP',
    svip: true,
    desktopClient: false,
    agentModeAvailable: true,
    customerServiceAvailable: true,
    defaultMode: 'LIGHT',
    availableModes: ['LIGHT', 'AGENT'],
    unavailableReason: null,
    customerServiceUnavailableReason: null,
    agentCapabilities: [],
  })),
}))
vi.mock('../api/mail-api', () => ({ getMailAccount: async () => ({ host: '', port: 993, username: '', ssl: true, folder: 'INBOX', enabled: false, passwordConfigured: false, version: -1, lastSyncAt: null, lastError: null, syncing: false }), saveMailAccount: vi.fn(), testMailAccount: vi.fn() }))
vi.mock('../api/telegram-api', () => ({
  getTelegramAccount: async () => ({
    configured: false,
    organizationId: 'org-1',
    hasBotToken: false,
    botId: null,
    botUsername: null,
    botDisplayName: null,
    botLink: null,
    apiBaseUrl: 'https://api.telegram.org',
    webhookUrl: null,
    recommendedWebhookPath: '/api/public/telegram/webhook/org-1',
    welcomeMessage: 'Hello! Thanks for reaching out.',
    enabled: false,
    pollingEnabled: true,
    lastUpdateId: 0,
    lastSyncAt: null,
    lastError: null,
    version: 0,
    updatedAt: null,
  }),
  saveTelegramAccount: vi.fn(),
  testTelegramAccount: vi.fn(),
  bindTelegramWebhook: vi.fn(),
  unbindTelegramWebhook: vi.fn(),
}))
vi.mock('../api/feishu-api', () => ({
  getFeishuAccount: async () => ({
    configured: false,
    organizationId: 'org-1',
    appId: '',
    hasAppSecret: false,
    hasVerificationToken: false,
    hasEncryptKey: false,
    apiBaseUrl: 'https://open.feishu.cn',
    botOpenId: null,
    botName: null,
    recommendedWebhookPath: '/api/public/feishu/webhook/org-1',
    enabled: false,
    lastEventAt: null,
    lastError: null,
    version: 0,
    updatedAt: null,
  }),
  saveFeishuAccount: vi.fn(),
  testFeishuAccount: vi.fn(),
}))

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

describe('SettingsPage', () => {
  it('手动保存加密模型配置后可以测试连接', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = fetchRequestUrl(input)
      const method = fetchRequestMethod(input, init)
      if (url.endsWith('/api/v1/ai/model') && method === 'PUT') {
        return new Response(JSON.stringify({ provider: 'QWEN', model: 'qwen3.7-plus', embeddingModel: 'qwen3.7-text-embedding-flash', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', apiKeyConfigured: true, ready: true, status: 'READY' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/ai/model/test') && method === 'POST') {
        return new Response(JSON.stringify({ provider: 'QWEN', model: 'qwen3.7-plus', status: 'CONNECTED', responsePreview: '连接成功', latencyMs: 328 }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/ai/model')) {
        return new Response(JSON.stringify({ provider: 'QWEN', model: 'qwen-plus', embeddingModel: 'qwen3.7-text-embedding-flash', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', apiKeyConfigured: false, ready: false, status: 'MISSING_API_KEY' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/email/settings')) {
        return new Response(JSON.stringify({ host: null, port: null, username: null, fromAddress: null, smtpAuth: true, starttlsEnabled: true, starttlsRequired: false, passwordConfigured: false, ready: false, status: 'MISSING_CONFIGURATION' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      return new Response(JSON.stringify({ service: 'sales-agent', status: 'UP', timestamp: '2026-08-25T08:00:00Z' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
    })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <SettingsPage />
      </QueryClientProvider>,
    )

    expect(await screen.findAllByText('待配置')).not.toHaveLength(0)
    await user.click(screen.getByRole('button', { name: /AI 模型与自主 Agent/ }))
    const modelSection = (await screen.findByRole('heading', { name: 'AI 模型' })).closest('section')
    expect(modelSection).not.toBeNull()
    const modelForm = within(modelSection!)
    expect(modelForm.getByDisplayValue('qwen-plus')).toBeInTheDocument()

    await user.clear(modelForm.getByLabelText('模型名称'))
    await user.type(modelForm.getByLabelText('模型名称'), 'qwen3.7-plus')
    await user.type(modelForm.getByLabelText('API Key'), 'sk-manual-test')
    await user.click(modelForm.getByRole('button', { name: '保存配置' }))

    expect(await modelForm.findByText('配置已加密保存。')).toBeInTheDocument()
    expect(modelForm.getByLabelText('API Key')).toHaveValue('')
    const saveCall = fetchMock.mock.calls.find(([input, init]) => (
      fetchRequestUrl(input).endsWith('/api/v1/ai/model')
      && fetchRequestMethod(input, init) === 'PUT'
    ))
    expect(saveCall).toBeDefined()
    expect(await fetchRequestJson(saveCall![0], saveCall![1])).toEqual({
      provider: 'QWEN',
      model: 'qwen3.7-plus',
      embeddingModel: 'qwen3.7-text-embedding-flash',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      apiKey: 'sk-manual-test',
    })

    await user.click(modelForm.getByRole('button', { name: '测试连接' }))

    expect(await modelForm.findByText(/连接成功 · 328 ms/)).toBeInTheDocument()
    expect(fetchMock.mock.calls.some(([input, init]) => (
      fetchRequestUrl(input).endsWith('/api/v1/ai/model/test')
      && fetchRequestMethod(input, init) === 'POST'
    ))).toBe(true)
  })

  it('支持为自主 Agent 单独配置火山引擎 Agent Plan、测试连接并查看按模型用量', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = fetchRequestUrl(input)
      const method = fetchRequestMethod(input, init)
      if (url.endsWith('/api/v1/ai/model') && method === 'PUT') {
        return new Response(JSON.stringify({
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
          },
          usage: {
            inputTokens: 1500,
            outputTokens: 500,
            cachedInputTokens: 0,
            totalTokens: 2000,
            successfulCalls: 3,
            lastCalledAt: '2026-11-28T06:00:00Z',
            remainingTokens: null,
            remainingStatus: 'CHAT_API_DOES_NOT_RETURN_ACCOUNT_REMAINING',
            memberAllocatedTokens: 400000,
            memberUsedTokens: 2000,
            memberRemainingTokens: 398000,
            models: [
              { provider: 'QWEN', model: 'qwen4-max', inputTokens: 1000, outputTokens: 300, cachedInputTokens: 0, totalTokens: 1300, successfulCalls: 2, lastCalledAt: '2026-11-28T06:00:00Z' },
              { provider: 'VOLCENGINE_ARK', model: 'doubao-seed-2.1-pro', inputTokens: 500, outputTokens: 200, cachedInputTokens: 0, totalTokens: 700, successfulCalls: 1, lastCalledAt: '2026-11-28T06:00:00Z' },
            ],
          },
        }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/ai/model/agent/test') && method === 'POST') {
        return new Response(JSON.stringify({ provider: 'VOLCENGINE_ARK', model: 'doubao-seed-2.1-pro', status: 'CONNECTED', responsePreview: 'OK', latencyMs: 412 }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/ai/model')) {
        return new Response(JSON.stringify({
          provider: 'QWEN',
          model: 'qwen4-max',
          embeddingModel: 'qwen3.7-text-embedding-flash',
          baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
          apiKeyConfigured: true,
          ready: true,
          status: 'READY',
          agent: {
            enabled: false,
            provider: 'VOLCENGINE_ARK',
            model: '',
            baseUrl: 'https://ark.cn-beijing.volces.com/api/plan/v3',
            apiKeyConfigured: false,
            ready: false,
            status: 'INHERIT_DEFAULT',
          },
          usage: {
            inputTokens: 1000,
            outputTokens: 300,
            cachedInputTokens: 0,
            totalTokens: 1300,
            successfulCalls: 2,
            lastCalledAt: '2026-11-28T06:00:00Z',
            remainingTokens: null,
            remainingStatus: 'CHAT_API_DOES_NOT_RETURN_ACCOUNT_REMAINING',
            memberAllocatedTokens: 400000,
            memberUsedTokens: 1300,
            memberRemainingTokens: 398700,
            models: [
              { provider: 'QWEN', model: 'qwen4-max', inputTokens: 1000, outputTokens: 300, cachedInputTokens: 0, totalTokens: 1300, successfulCalls: 2, lastCalledAt: '2026-11-28T06:00:00Z' },
            ],
          },
        }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/email/settings')) {
        return new Response(JSON.stringify({ host: null, port: null, username: null, fromAddress: null, smtpAuth: true, starttlsEnabled: true, starttlsRequired: false, passwordConfigured: false, ready: false, status: 'MISSING_CONFIGURATION' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      return new Response(JSON.stringify({ service: 'sales-agent', status: 'UP', timestamp: '2026-08-25T08:00:00Z' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
    })

    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <SettingsPage />
      </QueryClientProvider>,
    )

    await user.click(await screen.findByRole('button', { name: /AI 模型与自主 Agent/ }))
    const modelSection = (await screen.findByRole('heading', { name: 'AI 模型' })).closest('section')!
    const modelForm = within(modelSection)
    expect(await modelForm.findByText('按模型用量统计')).toBeInTheDocument()
    expect(modelForm.getByText('qwen4-max')).toBeInTheDocument()

    await user.click(modelForm.getByLabelText('启用自主 Agent 专用模型'))
    await user.type(modelForm.getByLabelText('Agent 模型名称'), 'doubao-seed-2.1-pro')
    await user.type(modelForm.getByLabelText('Agent API Key'), 'ark-plan-key')
    await user.click(modelForm.getByRole('button', { name: '保存配置' }))

    expect(await modelForm.findByText('配置已加密保存。')).toBeInTheDocument()
    expect(modelForm.getByText('doubao-seed-2.1-pro')).toBeInTheDocument()

    const saveCall = fetchMock.mock.calls.find(([input, init]) => (
      fetchRequestUrl(input).endsWith('/api/v1/ai/model')
      && fetchRequestMethod(input, init) === 'PUT'
    ))
    expect(await fetchRequestJson(saveCall![0], saveCall![1])).toEqual({
      provider: 'QWEN',
      model: 'qwen4-max',
      embeddingModel: 'qwen3.7-text-embedding-flash',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      agentEnabled: true,
      agentProvider: 'VOLCENGINE_ARK',
      agentModel: 'doubao-seed-2.1-pro',
      agentBaseUrl: 'https://ark.cn-beijing.volces.com/api/plan/v3',
      agentApiKey: 'ark-plan-key',
    })

    await user.click(modelForm.getByRole('button', { name: '测试 Agent 连接' }))
    expect(await modelForm.findByText(/Agent 连接成功 · doubao-seed-2\.1-pro · 412 ms/)).toBeInTheDocument()
  }, 15000)

  it('配置火山引擎 AK/SK 后可一键从控制面自动同步模型列表', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = fetchRequestUrl(input)
      const method = fetchRequestMethod(input, init)
      if (url.endsWith('/api/v1/ai/model') && method === 'PUT') {
        return new Response(JSON.stringify({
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
            availableModels: ['doubao-seed-2.1-pro'],
            controlPlaneCredentialsConfigured: true,
            modelsSyncedAt: null,
          },
        }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/ai/model/agent/sync-models') && method === 'POST') {
        return new Response(JSON.stringify({
          provider: 'VOLCENGINE_ARK',
          source: 'VOLCENGINE_OPENAPI',
          syncedCount: 2,
          models: ['doubao-seed-2.1-pro', 'glm-5.4'],
          syncedAt: '2026-12-01T06:00:00Z',
          status: {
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
              availableModels: ['doubao-seed-2.1-pro', 'glm-5.4'],
              controlPlaneCredentialsConfigured: true,
              modelsSyncedAt: '2026-12-01T06:00:00Z',
            },
          },
        }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/ai/model')) {
        return new Response(JSON.stringify({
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
            availableModels: ['doubao-seed-2.1-pro'],
            controlPlaneCredentialsConfigured: false,
            modelsSyncedAt: null,
          },
        }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/email/settings')) {
        return new Response(JSON.stringify({ host: null, port: null, username: null, fromAddress: null, smtpAuth: true, starttlsEnabled: true, starttlsRequired: false, passwordConfigured: false, ready: false, status: 'MISSING_CONFIGURATION' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      return new Response(JSON.stringify({ service: 'sales-agent', status: 'UP', timestamp: '2026-08-25T08:00:00Z' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
    })

    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <SettingsPage />
      </QueryClientProvider>,
    )

    await user.click(await screen.findByRole('button', { name: /AI 模型与自主 Agent/ }))
    const modelSection = (await screen.findByRole('heading', { name: 'AI 模型' })).closest('section')!
    const modelForm = within(modelSection)

    await user.type(await modelForm.findByLabelText('火山引擎 AccessKey ID'), 'AKLT-test')
    await user.type(modelForm.getByLabelText('火山引擎 SecretAccessKey'), 'SK-test')
    await user.click(modelForm.getByRole('button', { name: '保存配置' }))

    expect(await modelForm.findByText('配置已加密保存。')).toBeInTheDocument()
    const syncButton = modelForm.getByRole('button', { name: '同步模型列表' })
    expect(syncButton).toBeEnabled()
    await user.click(syncButton)

    expect(await modelForm.findByText('已自动同步 2 个可用模型')).toBeInTheDocument()
    expect(fetchMock.mock.calls.some(([input, init]) => (
      fetchRequestUrl(input).endsWith('/api/v1/ai/model/agent/sync-models')
      && fetchRequestMethod(input, init) === 'POST'
    ))).toBe(true)
  }, 15000)

  it('默认展示卡片式总览页，点击卡片可进入 Telegram Bot 等专属设置页并返回', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = fetchRequestUrl(input)
      if (url.endsWith('/api/v1/ai/model')) {
        return new Response(JSON.stringify({ provider: 'QWEN', model: 'qwen-plus', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', apiKeyConfigured: true, ready: true, status: 'READY' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/email/settings')) {
        return new Response(JSON.stringify({ host: 'smtp.qq.com', port: 465, username: 'sales@qq.com', fromAddress: 'sales@qq.com', smtpAuth: true, starttlsEnabled: true, starttlsRequired: false, passwordConfigured: true, ready: true, status: 'READY' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      return new Response(JSON.stringify({ service: 'sales-agent', status: 'UP', timestamp: '2026-12-04T05:00:00Z' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
    })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <SettingsPage />
      </QueryClientProvider>,
    )

    expect(await screen.findByText('个人专属配置')).toBeInTheDocument()
    expect(screen.getByText('团队共享配置')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /Telegram Bot 外贸客服/ }))
    expect(await screen.findByLabelText('Telegram Bot Token')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /返回全部设置/ }))
    expect(await screen.findByText('个人专属配置')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /飞书机器人（Feishu \/ Lark）/ }))
    expect(await screen.findByLabelText('飞书 App ID')).toBeInTheDocument()
  })

  it('网页普通版账号在设置页看到客服通道锁定提示，点击后进入解锁说明页', async () => {
    vi.spyOn(mcpChatApi, 'getMcpCapabilities').mockResolvedValueOnce({
      planCode: 'STARTER',
      svip: false,
      desktopClient: false,
      agentModeAvailable: false,
      customerServiceAvailable: false,
      defaultMode: 'LIGHT',
      availableModes: ['LIGHT'],
      unavailableReason: '自主 Agent 模式仅开放给桌面客户端和企业 SVIP 用户',
      customerServiceUnavailableReason: '智能客服通道（Telegram / 飞书）仅开放给桌面客户端和企业 SVIP 用户',
      agentCapabilities: [],
    })
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = fetchRequestUrl(input)
      if (url.endsWith('/api/v1/ai/model')) {
        return new Response(JSON.stringify({ provider: 'QWEN', model: 'qwen-plus', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', apiKeyConfigured: true, ready: true, status: 'READY' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/api/v1/email/settings')) {
        return new Response(JSON.stringify({ host: 'smtp.qq.com', port: 465, username: 'sales@qq.com', fromAddress: 'sales@qq.com', smtpAuth: true, starttlsEnabled: true, starttlsRequired: false, passwordConfigured: true, ready: true, status: 'READY' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      return new Response(JSON.stringify({ service: 'sales-agent', status: 'UP', timestamp: '2026-12-08T01:00:00Z' }), { status: 200, headers: { 'Content-Type': 'application/json' } })
    })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <SettingsPage />
      </QueryClientProvider>,
    )

    expect((await screen.findAllByText('未开通')).length).toBe(2)
    await user.click(screen.getByRole('button', { name: /飞书机器人（Feishu \/ Lark）/ }))
    expect(await screen.findByRole('heading', { name: '飞书机器人配置未解锁' })).toBeInTheDocument()
    expect(screen.queryByLabelText('飞书 App ID')).not.toBeInTheDocument()
  })
})
