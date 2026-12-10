import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import * as mcpChatApi from '../api/mcp-chat-api'
import * as telegramApi from '../api/telegram-api'
import { TelegramPage } from './TelegramPage'

vi.mock('../auth/use-auth', () => ({
  useAuth: () => ({ role: 'OWNER', displayName: '陈默' }),
  useIsGuest: () => false,
}))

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

vi.mock('../api/customers-api', () => ({
  getCustomers: async () => ({
    content: [],
    page: 0,
    size: 15,
    totalElements: 0,
    totalPages: 0,
    first: true,
    last: true,
  }),
}))

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

describe('TelegramPage', () => {
  it('支持查看海外买家询盘、AI 起草多语种回复、直发消息与一键建线索', async () => {
    const conv = {
      id: 'conv-1',
      chatId: '619820411',
      chatType: 'PRIVATE',
      username: 'marcus_solar_de',
      displayName: 'Marcus Weber',
      languageCode: 'de',
      customerId: null,
      customerName: null,
      ownerMemberId: null,
      ownerName: null,
      status: 'UNMATCHED',
      unreadCount: 1,
      lastInboundAt: '2026-12-04T08:00:00Z',
      lastMessageAt: '2026-12-04T08:00:00Z',
      lastMessagePreview: 'Need 500 pcs of 10kW hybrid inverters, FOB Ningbo price?',
      createdAt: '2026-12-04T07:50:00Z',
      updatedAt: '2026-12-04T08:00:00Z',
    }

    vi.spyOn(telegramApi, 'getTelegramAccount').mockResolvedValue({
      configured: true,
      organizationId: 'org-1',
      hasBotToken: true,
      botId: '7920412345',
      botUsername: 'export_sales_bot',
      botDisplayName: 'Export Sales Bot',
      botLink: 'https://t.me/export_sales_bot',
      apiBaseUrl: 'https://api.telegram.org',
      webhookUrl: null,
      recommendedWebhookPath: '/api/public/telegram/webhook/org-1',
      welcomeMessage: 'Hello!',
      enabled: true,
      pollingEnabled: true,
      lastUpdateId: 10,
      lastSyncAt: '2026-12-04T08:00:00Z',
      lastError: null,
      version: 1,
      updatedAt: '2026-12-04T08:00:00Z',
    })
    vi.spyOn(telegramApi, 'getTelegramConversations').mockResolvedValue({
      content: [conv],
      page: 0,
      size: 40,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.spyOn(telegramApi, 'getTelegramMessages').mockResolvedValue([
      {
        id: 'msg-1',
        conversationId: 'conv-1',
        telegramMessageId: 101,
        direction: 'INBOUND',
        messageType: 'TEXT',
        bodyText: 'Need 500 pcs of 10kW hybrid inverters, FOB Ningbo price?',
        attachmentName: null,
        deliveryStatus: 'RECEIVED',
        errorMessage: null,
        interactionId: null,
        senderMemberId: null,
        senderMemberName: null,
        occurredAt: '2026-12-04T08:00:00Z',
        createdAt: '2026-12-04T08:00:00Z',
      },
    ])
    const draftSpy = vi.spyOn(telegramApi, 'draftTelegramReply').mockResolvedValue({
      draft: 'Hallo Marcus, vielen Dank für Ihre Anfrage für 500 Stück 10kW Hybrid-Wechselrichter.',
      language: 'DE',
      knowledgeSources: ['产品规格书'],
      model: 'qwen-plus',
    })
    const sendSpy = vi.spyOn(telegramApi, 'sendTelegramMessage').mockResolvedValue({
      id: 'msg-2',
      conversationId: 'conv-1',
      telegramMessageId: 102,
      direction: 'OUTBOUND',
      messageType: 'TEXT',
      bodyText: 'Hallo Marcus, vielen Dank für Ihre Anfrage für 500 Stück 10kW Hybrid-Wechselrichter.',
      attachmentName: null,
      deliveryStatus: 'SENT',
      errorMessage: null,
      interactionId: null,
      senderMemberId: 'member-1',
      senderMemberName: '陈默',
      occurredAt: '2026-12-04T08:01:00Z',
      createdAt: '2026-12-04T08:01:00Z',
    })
    const createLeadSpy = vi.spyOn(telegramApi, 'createLeadFromTelegram').mockResolvedValue({
      ...conv,
      customerId: 'cust-99',
      customerName: 'Weber Solar GmbH',
      status: 'OPEN',
    })

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <TelegramPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('https://t.me/export_sales_bot')).toBeInTheDocument()
    expect(await screen.findByRole('heading', { name: 'Marcus Weber' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /AI 起草回复/ }))
    expect(draftSpy).toHaveBeenCalledWith('conv-1', expect.objectContaining({ targetLanguage: 'AUTO', useKnowledgeBase: true }))
    const composer = screen.getByLabelText('Telegram 回复内容')
    expect(composer).toHaveValue('Hallo Marcus, vielen Dank für Ihre Anfrage für 500 Stück 10kW Hybrid-Wechselrichter.')
    expect(await screen.findByText(/已参考企业知识库：产品规格书/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /发送给客户/ }))
    expect(sendSpy).toHaveBeenCalledWith(
      'conv-1',
      'Hallo Marcus, vielen Dank für Ihre Anfrage für 500 Stück 10kW Hybrid-Wechselrichter.',
      null,
    )
    expect(await screen.findByText('回复已发送至客户 Telegram。')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /一键建线索/ }))
    const companyInput = await screen.findByLabelText('公司或买家名称')
    await user.clear(companyInput)
    await user.type(companyInput, 'Weber Solar GmbH')
    await user.click(screen.getByRole('button', { name: '创建并关联' }))
    expect(createLeadSpy).toHaveBeenCalledWith('conv-1', expect.objectContaining({
      company: 'Weber Solar GmbH',
      contactName: 'Marcus Weber',
    }))
  })

  it('群聊会话固定展示群名称与发言买家，并支持引用回复指定消息', async () => {
    const groupConv = {
      id: 'conv-group-1',
      chatId: '-1002298410221',
      chatType: 'SUPERGROUP',
      username: null,
      displayName: 'Europe Solar Procurement Group',
      languageCode: 'en',
      customerId: null,
      customerName: null,
      ownerMemberId: null,
      ownerName: null,
      status: 'UNMATCHED',
      unreadCount: 1,
      lastInboundAt: '2026-12-04T09:00:00Z',
      lastMessageAt: '2026-12-04T09:00:00Z',
      lastMessagePreview: 'Tomasz Nowak: Warranty terms for 300 pcs?',
      createdAt: '2026-12-04T08:50:00Z',
      updatedAt: '2026-12-04T09:00:00Z',
    }

    vi.spyOn(telegramApi, 'getTelegramAccount').mockResolvedValue({
      configured: true,
      organizationId: 'org-1',
      hasBotToken: true,
      botId: '7920412345',
      botUsername: 'export_sales_bot',
      botDisplayName: 'Export Sales Bot',
      botLink: 'https://t.me/export_sales_bot',
      apiBaseUrl: 'https://api.telegram.org',
      webhookUrl: 'https://ai.likeasuka.icu/api/public/telegram/webhook/org-1',
      recommendedWebhookPath: '/api/public/telegram/webhook/org-1',
      welcomeMessage: 'Hello!',
      enabled: true,
      pollingEnabled: false,
      lastUpdateId: 20,
      lastSyncAt: '2026-12-04T09:00:00Z',
      lastError: null,
      version: 1,
      updatedAt: '2026-12-04T09:00:00Z',
    })
    vi.spyOn(telegramApi, 'getTelegramConversations').mockResolvedValue({
      content: [groupConv],
      page: 0,
      size: 40,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.spyOn(telegramApi, 'getTelegramMessages').mockResolvedValue([
      {
        id: 'msg-g-1',
        conversationId: 'conv-group-1',
        telegramMessageId: 302,
        direction: 'INBOUND',
        messageType: 'TEXT',
        bodyText: 'Warranty terms for 300 pcs?',
        attachmentName: null,
        deliveryStatus: 'RECEIVED',
        errorMessage: null,
        interactionId: null,
        senderMemberId: null,
        senderMemberName: null,
        senderDisplayName: 'Tomasz Nowak',
        senderUsername: 'tomasz_pl',
        replyToTelegramMessageId: null,
        occurredAt: '2026-12-04T09:00:00Z',
        createdAt: '2026-12-04T09:00:00Z',
      },
    ])
    const draftSpy = vi.spyOn(telegramApi, 'draftTelegramReply').mockResolvedValue({
      draft: 'Hi Tomasz, we offer a 5-year standard warranty for 300 pcs.',
      language: 'EN',
      knowledgeSources: [],
      model: 'qwen-plus',
    })
    const sendSpy = vi.spyOn(telegramApi, 'sendTelegramMessage').mockResolvedValue({
      id: 'msg-g-2',
      conversationId: 'conv-group-1',
      telegramMessageId: 303,
      direction: 'OUTBOUND',
      messageType: 'TEXT',
      bodyText: 'Hi Tomasz, we offer a 5-year standard warranty for 300 pcs.',
      attachmentName: null,
      deliveryStatus: 'SENT',
      errorMessage: null,
      interactionId: null,
      senderMemberId: 'member-1',
      senderMemberName: '陈默',
      senderDisplayName: null,
      senderUsername: null,
      replyToTelegramMessageId: 302,
      occurredAt: '2026-12-04T09:01:00Z',
      createdAt: '2026-12-04T09:01:00Z',
    })

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <TelegramPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByRole('heading', { name: 'Europe Solar Procurement Group' })).toBeInTheDocument()
    expect(screen.getAllByText('群聊').length).toBeGreaterThanOrEqual(1)
    expect(await screen.findByText('@tomasz_pl')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /引用回复/ }))
    expect(await screen.findByText(/正在引用回复 Tomasz Nowak/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /AI 起草回复/ }))
    expect(draftSpy).toHaveBeenCalledWith('conv-group-1', expect.objectContaining({
      replyToTelegramMessageId: 302,
    }))

    await user.click(screen.getByRole('button', { name: /发送给客户/ }))
    expect(sendSpy).toHaveBeenCalledWith(
      'conv-group-1',
      'Hi Tomasz, we offer a 5-year standard warranty for 300 pcs.',
      302,
    )
  })

  it('未开通 SVIP 的团队进入时以预览模式展示、禁用操作且不请求受限客服接口', async () => {
    vi.spyOn(mcpChatApi, 'getMcpCapabilities').mockResolvedValueOnce({
      planCode: 'STARTER',
      svip: false,
      desktopClient: false,
      agentModeAvailable: false,
      customerServiceAvailable: false,
      defaultMode: 'LIGHT',
      availableModes: ['LIGHT'],
      unavailableReason: '当前团队暂未开通 Agent 模式权限，升级企业 SVIP 套餐后即可使用',
      customerServiceUnavailableReason: '当前团队暂未开通智能客服权限，升级企业 SVIP 套餐后即可使用 Telegram 与飞书客服',
      agentCapabilities: [],
    })
    const accountSpy = vi.spyOn(telegramApi, 'getTelegramAccount')
    const convSpy = vi.spyOn(telegramApi, 'getTelegramConversations')

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <TelegramPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/暂未开通「智能客服」权限/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /同步消息/ })).toBeDisabled()
    expect(accountSpy).not.toHaveBeenCalled()
    expect(convSpy).not.toHaveBeenCalled()
  })

  it('默认展示全部会话；即使切到待回复标签发送回复后仍保持当前聊天窗口不跳走', async () => {
    const conv = {
      id: 'conv-stay-1',
      chatId: '8709718777',
      chatType: 'PRIVATE',
      username: 'ritu_buyer',
      displayName: 'Ri Tu',
      languageCode: 'en',
      customerId: null,
      customerName: null,
      ownerMemberId: null,
      ownerName: null,
      status: 'OPEN',
      unreadCount: 1,
      lastInboundAt: '2026-12-10T06:00:00Z',
      lastMessageAt: '2026-12-10T06:00:00Z',
      lastMessagePreview: 'Please send quotation',
      createdAt: '2026-12-10T05:50:00Z',
      updatedAt: '2026-12-10T06:00:00Z',
    }
    let replied = false

    vi.spyOn(telegramApi, 'getTelegramAccount').mockResolvedValue({
      configured: true,
      organizationId: 'org-1',
      hasBotToken: true,
      botId: '7920412345',
      botUsername: 'export_sales_bot',
      botDisplayName: 'Export Sales Bot',
      botLink: 'https://t.me/export_sales_bot',
      apiBaseUrl: 'https://api.telegram.org',
      webhookUrl: null,
      recommendedWebhookPath: '/api/public/telegram/webhook/org-1',
      welcomeMessage: 'Hello!',
      enabled: true,
      pollingEnabled: true,
      lastUpdateId: 10,
      lastSyncAt: '2026-12-10T06:00:00Z',
      lastError: null,
      version: 1,
      updatedAt: '2026-12-10T06:00:00Z',
    })
    const convSpy = vi.spyOn(telegramApi, 'getTelegramConversations').mockImplementation(async (filter) => ({
      content: filter === 'PENDING' && replied ? [] : [{ ...conv, status: replied ? 'REPLIED' : 'OPEN' }],
      page: 0,
      size: 40,
      totalElements: filter === 'PENDING' && replied ? 0 : 1,
      totalPages: 1,
      first: true,
      last: true,
    }))
    vi.spyOn(telegramApi, 'getTelegramMessages').mockResolvedValue([])
    vi.spyOn(telegramApi, 'sendTelegramMessage').mockImplementation(async () => {
      replied = true
      return {
        id: 'msg-sent',
        conversationId: 'conv-stay-1',
        telegramMessageId: 500,
        direction: 'OUTBOUND',
        messageType: 'TEXT',
        bodyText: 'Sure, sending the quote shortly.',
        attachmentName: null,
        deliveryStatus: 'SENT',
        errorMessage: null,
        interactionId: null,
        senderMemberId: 'member-1',
        senderMemberName: '陈默',
        occurredAt: '2026-12-10T06:01:00Z',
        createdAt: '2026-12-10T06:01:00Z',
      }
    })

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <TelegramPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByRole('heading', { name: 'Ri Tu' })).toBeInTheDocument()
    expect(convSpy).toHaveBeenCalledWith('ALL', '', 0, 40)

    await user.click(screen.getByRole('tab', { name: '待回复' }))
    expect(await screen.findByRole('heading', { name: 'Ri Tu' })).toBeInTheDocument()

    await user.type(screen.getByLabelText('Telegram 回复内容'), 'Sure, sending the quote shortly.')
    await user.click(screen.getByRole('button', { name: /发送给客户/ }))

    expect(await screen.findByText('回复已发送至客户 Telegram。')).toBeInTheDocument()
    // 即使在「待回复」筛选下该会话已被移除出左侧列表，右侧聊天窗仍稳定停留在 Ri Tu 不跳走
    expect(screen.getByRole('heading', { name: 'Ri Tu' })).toBeInTheDocument()
  })
})
