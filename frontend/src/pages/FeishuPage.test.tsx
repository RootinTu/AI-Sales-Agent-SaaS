import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import * as feishuApi from '../api/feishu-api'
import * as mcpChatApi from '../api/mcp-chat-api'
import { FeishuPage } from './FeishuPage'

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

describe('FeishuPage', () => {
  it('支持查看飞书外部客户群询盘、引用回复、AI 起草直发与一键建线索', async () => {
    const conv = {
      id: 'fs-conv-1',
      chatId: 'oc_ext_group_01',
      chatType: 'GROUP',
      displayName: '星辰新能源采购对接群',
      customerId: null,
      customerName: null,
      ownerMemberId: null,
      ownerName: null,
      status: 'UNMATCHED',
      unreadCount: 1,
      lastInboundAt: '2026-12-07T02:00:00Z',
      lastMessageAt: '2026-12-07T02:00:00Z',
      lastMessagePreview: '赵明远: 请问 20 套含 13% 专票报价多久能给？',
      createdAt: '2026-12-07T01:50:00Z',
      updatedAt: '2026-12-07T02:00:00Z',
    }

    vi.spyOn(feishuApi, 'getFeishuAccount').mockResolvedValue({
      configured: true,
      organizationId: 'org-1',
      appId: 'cli_demo',
      hasAppSecret: true,
      hasVerificationToken: true,
      hasEncryptKey: false,
      apiBaseUrl: 'https://open.feishu.cn',
      botOpenId: 'ou_bot_1',
      botName: 'AI 销售客服助手',
      recommendedWebhookPath: '/api/public/feishu/webhook/org-1',
      enabled: true,
      lastEventAt: '2026-12-07T02:00:00Z',
      lastError: null,
      version: 1,
      updatedAt: '2026-12-07T02:00:00Z',
    })
    vi.spyOn(feishuApi, 'getFeishuConversations').mockResolvedValue({
      content: [conv],
      page: 0,
      size: 40,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.spyOn(feishuApi, 'getFeishuMessages').mockResolvedValue([
      {
        id: 'fs-msg-1',
        conversationId: 'fs-conv-1',
        feishuMessageId: 'om_901',
        direction: 'INBOUND',
        messageType: 'TEXT',
        bodyText: '请问 20 套含 13% 专票报价多久能给？',
        attachmentName: null,
        deliveryStatus: 'RECEIVED',
        errorMessage: null,
        interactionId: null,
        senderMemberId: null,
        senderMemberName: null,
        senderOpenId: 'ou_zhao',
        senderDisplayName: '赵明远',
        replyToFeishuMessageId: null,
        occurredAt: '2026-12-07T02:00:00Z',
        createdAt: '2026-12-07T02:00:00Z',
      },
    ])
    const draftSpy = vi.spyOn(feishuApi, 'draftFeishuReply').mockResolvedValue({
      draft: '赵总您好，20 套储能逆变器含 13% 专票报价单今天下午发您确认。',
      language: 'ZH',
      knowledgeSources: ['报价与税率政策'],
      model: 'qwen-plus',
    })
    const sendSpy = vi.spyOn(feishuApi, 'sendFeishuMessage').mockResolvedValue({
      id: 'fs-msg-2',
      conversationId: 'fs-conv-1',
      feishuMessageId: 'om_902',
      direction: 'OUTBOUND',
      messageType: 'TEXT',
      bodyText: '赵总您好，20 套储能逆变器含 13% 专票报价单今天下午发您确认。',
      attachmentName: null,
      deliveryStatus: 'SENT',
      errorMessage: null,
      interactionId: null,
      senderMemberId: 'member-1',
      senderMemberName: '陈默',
      senderOpenId: null,
      senderDisplayName: null,
      replyToFeishuMessageId: 'om_901',
      occurredAt: '2026-12-07T02:01:00Z',
      createdAt: '2026-12-07T02:01:00Z',
    })
    const createLeadSpy = vi.spyOn(feishuApi, 'createLeadFromFeishu').mockResolvedValue({
      ...conv,
      customerId: 'cust-101',
      customerName: '星辰新能源有限公司',
      status: 'OPEN',
    })

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <FeishuPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('机器人：AI 销售客服助手')).toBeInTheDocument()
    expect(await screen.findByRole('heading', { name: '星辰新能源采购对接群' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /引用回复/ }))
    expect(await screen.findByText(/正在引用回复 赵明远/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /AI 起草回复/ }))
    expect(draftSpy).toHaveBeenCalledWith('fs-conv-1', expect.objectContaining({
      targetLanguage: 'ZH',
      useKnowledgeBase: true,
      replyToFeishuMessageId: 'om_901',
    }))
    expect(screen.getByLabelText('飞书回复内容')).toHaveValue(
      '赵总您好，20 套储能逆变器含 13% 专票报价单今天下午发您确认。',
    )

    await user.click(screen.getByRole('button', { name: '插入 Emoji 表情' }))
    await user.click(screen.getByRole('button', { name: '表情 🤝' }))
    expect(screen.getByLabelText('飞书回复内容')).toHaveValue(
      '赵总您好，20 套储能逆变器含 13% 专票报价单今天下午发您确认。🤝',
    )

    await user.click(screen.getByRole('button', { name: /发送给客户/ }))
    expect(sendSpy).toHaveBeenCalledWith(
      'fs-conv-1',
      '赵总您好，20 套储能逆变器含 13% 专票报价单今天下午发您确认。🤝',
      'om_901',
    )
    expect(await screen.findByText('回复已发送至飞书会话。')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /一键建线索/ }))
    const companyInput = await screen.findByLabelText('公司或客户名称')
    await user.clear(companyInput)
    await user.type(companyInput, '星辰新能源有限公司')
    await user.click(screen.getByRole('button', { name: '创建并关联' }))
    expect(createLeadSpy).toHaveBeenCalledWith('fs-conv-1', expect.objectContaining({
      company: '星辰新能源有限公司',
      contactName: '赵明远',
    }))
  })

  it('未开通 SVIP 的团队进入飞书客服页时以预览模式展示、禁用操作且不请求受限接口', async () => {
    vi.spyOn(mcpChatApi, 'getMcpCapabilities').mockResolvedValueOnce({
      planCode: 'PRO',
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
    const accountSpy = vi.spyOn(feishuApi, 'getFeishuAccount')
    const convSpy = vi.spyOn(feishuApi, 'getFeishuConversations')

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <FeishuPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/暂未开通「智能客服」权限/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /刷新消息/ })).toBeDisabled()
    expect(accountSpy).not.toHaveBeenCalled()
    expect(convSpy).not.toHaveBeenCalled()
  })
})
