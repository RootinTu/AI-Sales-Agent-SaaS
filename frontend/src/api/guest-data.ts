import type { Customer } from './customers-api'
import { commercialGuestData } from '../data/commercial-demo'
import type { Lead } from './leads-api'
import type { KnowledgeAnswer, KnowledgeDocument } from './knowledge-api'
import type { FollowUp } from './follow-ups-api'
import type { MailMessage } from './mail-api'
import type { FeishuConversation, FeishuMessage } from './feishu-api'
import type { TelegramConversation, TelegramMessage } from './telegram-api'

const now = new Date().toISOString()
const later = new Date(Date.now() + 86400000).toISOString()
const guestMail: MailMessage[] = [
  { id: 'demo-mail-1', customerId: 'demo-customer-1', customerName: '云岚科技', direction: 'INBOUND', status: 'RECEIVED', fromAddress: 'lin@example.com', recipients: ['sales@example.com'], subject: 'Re: 销售协同方案评审', bodyText: '陈经理您好，方案已看过。我们想进一步确认私有化部署周期、数据迁移范围和年度费用。周四下午可以安排一次技术评审吗？\n\n林婉清', attachmentNames: [], occurredAt: now, threadId: 'demo-mail-thread', parentId: 'demo-mail-2', version: 0, replyApprovalId: null, approvalStatus: null, actionStatus: null },
  { id: 'demo-mail-2', customerId: 'demo-customer-1', customerName: '云岚科技', direction: 'OUTBOUND', status: 'SENT', fromAddress: 'sales@example.com', recipients: ['lin@example.com'], subject: '销售协同方案评审', bodyText: '林总您好，现发送销售协同初步方案，请您查阅。期待进一步确认评审安排。', attachmentNames: ['销售协同方案.pdf'], occurredAt: new Date(Date.now() - 86400000).toISOString(), threadId: 'demo-mail-thread', parentId: null, version: 0, replyApprovalId: null, approvalStatus: null, actionStatus: null },
  { id: 'demo-mail-3', customerId: null, customerName: null, direction: 'INBOUND', status: 'UNMATCHED', fromAddress: 'buyer@example.com', recipients: ['sales@example.com'], subject: '咨询产品演示', bodyText: '您好，希望了解贵司产品并预约演示，请联系。', attachmentNames: [], occurredAt: now, threadId: 'demo-mail-thread-2', parentId: null, version: 0, replyApprovalId: null, approvalStatus: null, actionStatus: null },
]
const guestTelegramConversations: TelegramConversation[] = [
  {
    id: 'demo-tg-conv-1',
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
    unreadCount: 2,
    lastInboundAt: now,
    lastMessageAt: now,
    lastMessagePreview: 'Hi, we need 500 pcs of 10kW hybrid inverters with CE cert. FOB Ningbo price?',
    createdAt: new Date(Date.now() - 7200_000).toISOString(),
    updatedAt: now,
  },
  {
    id: 'demo-tg-conv-2',
    chatId: '740112985',
    chatType: 'PRIVATE',
    username: 'alexey_cnc_ru',
    displayName: 'Alexey Petrov',
    languageCode: 'ru',
    customerId: 'demo-customer-2',
    customerName: '恒川智造',
    ownerMemberId: 'demo-owner',
    ownerName: '陈默',
    status: 'REPLIED',
    unreadCount: 0,
    lastInboundAt: new Date(Date.now() - 3600_000).toISOString(),
    lastMessageAt: new Date(Date.now() - 1800_000).toISOString(),
    lastMessagePreview: 'Thanks! We have received the revised catalog and will confirm the sample order tomorrow.',
    createdAt: new Date(Date.now() - 86400_000).toISOString(),
    updatedAt: new Date(Date.now() - 1800_000).toISOString(),
  },
  {
    id: 'demo-tg-conv-3',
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
    unreadCount: 2,
    lastInboundAt: now,
    lastMessageAt: now,
    lastMessagePreview: 'Tomasz Nowak: Could you confirm warranty terms and Warsaw delivery lead time?',
    createdAt: new Date(Date.now() - 5400_000).toISOString(),
    updatedAt: now,
  },
]
const guestTelegramMessages: Record<string, TelegramMessage[]> = {
  'demo-tg-conv-1': [
    {
      id: 'demo-tg-msg-1',
      conversationId: 'demo-tg-conv-1',
      telegramMessageId: 101,
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: '/start',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: null,
      senderMemberId: null,
      senderMemberName: null,
      occurredAt: new Date(Date.now() - 600_000).toISOString(),
      createdAt: new Date(Date.now() - 600_000).toISOString(),
    },
    {
      id: 'demo-tg-msg-2',
      conversationId: 'demo-tg-conv-1',
      telegramMessageId: 102,
      direction: 'OUTBOUND',
      messageType: 'TEXT',
      bodyText: 'Hello! Thanks for reaching out. Please share the products, quantity, and destination port you are interested in, and our sales specialist will reply shortly.',
      attachmentName: null,
      deliveryStatus: 'SENT',
      errorMessage: null,
      interactionId: null,
      senderMemberId: null,
      senderMemberName: '自动欢迎语',
      occurredAt: new Date(Date.now() - 590_000).toISOString(),
      createdAt: new Date(Date.now() - 590_000).toISOString(),
    },
    {
      id: 'demo-tg-msg-3',
      conversationId: 'demo-tg-conv-1',
      telegramMessageId: 103,
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: 'Hi, we need 500 pcs of 10kW hybrid inverters with CE & VDE cert for Hamburg port. Can you share FOB Ningbo price and lead time?',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: null,
      senderMemberId: null,
      senderMemberName: null,
      occurredAt: now,
      createdAt: now,
    },
  ],
  'demo-tg-conv-2': [
    {
      id: 'demo-tg-msg-4',
      conversationId: 'demo-tg-conv-2',
      telegramMessageId: 201,
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: 'Добрый день! Нужен прайс-лист на ЧПУ станки с доставкой в Москву.',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: 'demo-interaction',
      senderMemberId: null,
      senderMemberName: null,
      occurredAt: new Date(Date.now() - 3600_000).toISOString(),
      createdAt: new Date(Date.now() - 3600_000).toISOString(),
    },
    {
      id: 'demo-tg-msg-5',
      conversationId: 'demo-tg-conv-2',
      telegramMessageId: 202,
      direction: 'OUTBOUND',
      messageType: 'TEXT',
      bodyText: 'Здравствуйте, Алексей! Отправляем актуальный прайс-лист и сроки поставки до Москвы (25-30 дней). Подскажите, какие модели вас интересуют?',
      attachmentName: null,
      deliveryStatus: 'SENT',
      errorMessage: null,
      interactionId: 'demo-interaction',
      senderMemberId: 'demo-owner',
      senderMemberName: '陈默',
      occurredAt: new Date(Date.now() - 1800_000).toISOString(),
      createdAt: new Date(Date.now() - 1800_000).toISOString(),
    },
  ],
  'demo-tg-conv-3': [
    {
      id: 'demo-tg-msg-6',
      conversationId: 'demo-tg-conv-3',
      telegramMessageId: 301,
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: 'Hi team, we are comparing 10kW hybrid inverter suppliers for Q1 Europe stock.',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: null,
      senderMemberId: null,
      senderMemberName: null,
      senderDisplayName: 'Elena Schmidt',
      senderUsername: 'elena_solar_eu',
      replyToTelegramMessageId: null,
      occurredAt: new Date(Date.now() - 900_000).toISOString(),
      createdAt: new Date(Date.now() - 900_000).toISOString(),
    },
    {
      id: 'demo-tg-msg-7',
      conversationId: 'demo-tg-conv-3',
      telegramMessageId: 302,
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: 'Could you confirm warranty terms and Warsaw delivery lead time for 300 units?',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: null,
      senderMemberId: null,
      senderMemberName: null,
      senderDisplayName: 'Tomasz Nowak',
      senderUsername: 'tomasz_pl',
      replyToTelegramMessageId: 301,
      occurredAt: now,
      createdAt: now,
    },
  ],
}
const guestFeishuConversations: FeishuConversation[] = [
  {
    id: 'demo-fs-conv-1',
    chatId: 'oc_demo_external_group_01',
    chatType: 'GROUP',
    displayName: '星辰新能源 × 华东设备采购对接群',
    customerId: null,
    customerName: null,
    ownerMemberId: null,
    ownerName: null,
    status: 'UNMATCHED',
    unreadCount: 2,
    lastInboundAt: now,
    lastMessageAt: now,
    lastMessagePreview: '赵明远: 请问 20 套储能逆变器含 13% 专票报价和交付周期大概多久？',
    createdAt: new Date(Date.now() - 3600_000).toISOString(),
    updatedAt: now,
  },
  {
    id: 'demo-fs-conv-2',
    chatId: 'oc_demo_p2p_02',
    chatType: 'P2P',
    displayName: '林婉清',
    customerId: 'demo-customer-1',
    customerName: '云岚科技',
    ownerMemberId: 'demo-owner',
    ownerName: '陈默',
    status: 'REPLIED',
    unreadCount: 0,
    lastInboundAt: new Date(Date.now() - 7200_000).toISOString(),
    lastMessageAt: new Date(Date.now() - 3600_000).toISOString(),
    lastMessagePreview: '好的，明天下午 2 点我们在飞书会议同步方案细节。',
    createdAt: new Date(Date.now() - 86400_000).toISOString(),
    updatedAt: new Date(Date.now() - 3600_000).toISOString(),
  },
]
const guestFeishuMessages: Record<string, FeishuMessage[]> = {
  'demo-fs-conv-1': [
    {
      id: 'demo-fs-msg-1',
      conversationId: 'demo-fs-conv-1',
      feishuMessageId: 'om_demo_001',
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: '各位好，我们下个月苏州工厂二期扩建，计划采购 20 套储能逆变器，想先了解下产品参数。',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: null,
      senderMemberId: null,
      senderMemberName: null,
      senderOpenId: 'ou_demo_li',
      senderDisplayName: '李工（采购技术）',
      replyToFeishuMessageId: null,
      occurredAt: new Date(Date.now() - 900_000).toISOString(),
      createdAt: new Date(Date.now() - 900_000).toISOString(),
    },
    {
      id: 'demo-fs-msg-2',
      conversationId: 'demo-fs-conv-1',
      feishuMessageId: 'om_demo_002',
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: '请问 20 套含 13% 专票报价和交付周期大概多久？支持现场调试吗？',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: null,
      senderMemberId: null,
      senderMemberName: null,
      senderOpenId: 'ou_demo_zhao',
      senderDisplayName: '赵明远',
      replyToFeishuMessageId: 'om_demo_001',
      occurredAt: now,
      createdAt: now,
    },
  ],
  'demo-fs-conv-2': [
    {
      id: 'demo-fs-msg-3',
      conversationId: 'demo-fs-conv-2',
      feishuMessageId: 'om_demo_003',
      direction: 'INBOUND',
      messageType: 'TEXT',
      bodyText: '陈经理，私有化部署清单我这边看完了，明天下午方便过一下商务条款吗？',
      attachmentName: null,
      deliveryStatus: 'RECEIVED',
      errorMessage: null,
      interactionId: 'demo-interaction',
      senderMemberId: null,
      senderMemberName: null,
      senderOpenId: 'ou_demo_lin',
      senderDisplayName: '林婉清',
      replyToFeishuMessageId: null,
      occurredAt: new Date(Date.now() - 7200_000).toISOString(),
      createdAt: new Date(Date.now() - 7200_000).toISOString(),
    },
    {
      id: 'demo-fs-msg-4',
      conversationId: 'demo-fs-conv-2',
      feishuMessageId: 'om_demo_004',
      direction: 'OUTBOUND',
      messageType: 'TEXT',
      bodyText: '好的林总，明天下午 2 点我们在飞书会议同步方案与商务条款，稍后把正式版报价单发您审阅。',
      attachmentName: null,
      deliveryStatus: 'SENT',
      errorMessage: null,
      interactionId: 'demo-interaction',
      senderMemberId: 'demo-owner',
      senderMemberName: '陈默',
      senderOpenId: null,
      senderDisplayName: null,
      replyToFeishuMessageId: 'om_demo_003',
      occurredAt: new Date(Date.now() - 3600_000).toISOString(),
      createdAt: new Date(Date.now() - 3600_000).toISOString(),
    },
  ],
}
const owners = [{ id: 'demo-owner', name: '陈默' }, { id: 'demo-owner-2', name: '李昕' }]
const customers: Customer[] = [
  { id: 'demo-customer-1', name: '云岚科技', industry: '软件服务', website: null, employeeRange: '200-500', stage: 'PROPOSAL', status: 'ACTIVE', source: 'CHAT', ownerMemberId: owners[0].id, ownerName: owners[0].name, score: 92, estimatedValue: 180000, nextAction: '确认方案范围与评审时间', lastInteractionAt: now, nextFollowUpAt: later, primaryContact: { name: '林婉清', email: 'lin@example.com', phone: '13800000001' }, createdAt: now, updatedAt: now, version: 0 },
  { id: 'demo-customer-2', name: '恒川智造', industry: '机械制造', website: null, employeeRange: '500-1000', stage: 'DISCOVERY', status: 'ACTIVE', source: 'IMPORT', ownerMemberId: owners[1].id, ownerName: owners[1].name, score: 86, estimatedValue: 260000, nextAction: '安排技术交流', lastInteractionAt: now, nextFollowUpAt: later, primaryContact: { name: '周启明', email: 'zhou@example.com', phone: '13800000002' }, createdAt: now, updatedAt: now, version: 0 },
]
const guestFollowUps: FollowUp[] = [
  { id: 'demo-task-1', customerId: customers[0].id, customerName: customers[0].name, ownerMemberId: owners[0].id, ownerName: owners[0].name, status: 'OPEN', dueAt: new Date(Date.now() + 15 * 60_000).toISOString(), priority: 90, intentLevel: 'HIGH', riskLevel: 'LOW', reason: '客户希望确认方案范围', recommendedActionType: 'CALL', recommendedAction: { title: '确认方案评审时间', source: 'AI_AGENT' }, origin: 'AI', version: 0, createdAt: now, completedAt: null },
  { id: 'demo-task-2', customerId: customers[1].id, customerName: customers[1].name, ownerMemberId: owners[0].id, ownerName: owners[0].name, status: 'OPEN', dueAt: new Date(Date.now() - 2 * 3600_000).toISOString(), priority: 60, intentLevel: null, riskLevel: null, reason: '客户已连续 7 天未联系', recommendedActionType: 'OTHER', recommendedAction: { title: '了解技术方案评估进度', source: 'AUTOMATION' }, origin: 'RULE', version: 0, createdAt: now, completedAt: null },
  { id: 'demo-task-3', customerId: customers[0].id, customerName: customers[0].name, ownerMemberId: owners[0].id, ownerName: owners[0].name, status: 'COMPLETED', dueAt: new Date(Date.now() - 86400_000).toISOString(), priority: 30, intentLevel: null, riskLevel: null, reason: '已确认参会人员', recommendedActionType: 'MEETING', recommendedAction: { title: '预约产品演示', source: 'MANUAL' }, origin: 'MANUAL', version: 1, createdAt: now, completedAt: now },
]
const leads: Lead[] = [
  { id: 'demo-lead-1', company: '星河数字', industry: '软件服务', contactName: '张宁', contactEmail: 'zhang@example.com', contactPhone: '13800000003', contactTitle: '销售经理', source: 'IMPORT', status: 'NEW', ownerMemberId: null, ownerName: null, score: 72, nextAction: '了解客户团队规模', nextFollowUpAt: later, lastActivityAt: null, createdAt: now, updatedAt: now },
  { id: 'demo-lead-2', company: '远航制造', industry: '机械制造', contactName: '王怡', contactEmail: 'wang@example.com', contactPhone: '13800000004', contactTitle: '业务负责人', source: 'MANUAL', status: 'CONTACTED', ownerMemberId: owners[0].id, ownerName: owners[0].name, score: 83, nextAction: '预约产品演示', nextFollowUpAt: later, lastActivityAt: now, createdAt: now, updatedAt: now },
]
export const guestDocuments: KnowledgeDocument[] = [
  { id: 'demo-knowledge-1', title: '销售报价与折扣审批', category: 'POLICY', visibility: 'TEAM', status: 'READY', enabled: true, chunkCount: 1, characterCount: 49, errorMessage: null, revision: 1, version: 0, filename: '销售报价与折扣审批.txt', sizeBytes: 147, uploadedByName: '陈默', createdAt: now, updatedAt: now, canManage: false },
  { id: 'demo-knowledge-2', title: '产品介绍与常见问题', category: 'PRODUCT', visibility: 'TEAM', status: 'READY', enabled: true, chunkCount: 1, characterCount: 43, errorMessage: null, revision: 1, version: 0, filename: '产品介绍.txt', sizeBytes: 129, uploadedByName: '李昕', createdAt: now, updatedAt: now, canManage: false },
]
const guestTexts: Record<string, string> = {
  'demo-knowledge-1': '发送正式报价前需销售经理审批。低于标准价格九折时，还需销售总监审批。以上为模拟资料。',
  'demo-knowledge-2': '产品支持客户管理、跟进任务和销售协作，可根据团队需求安排产品演示。以上为模拟资料。',
}
function page<T>(items: T[], params: URLSearchParams) {
  const index = Math.max(0, Number(params.get('page')) || 0)
  const size = Math.max(1, Number(params.get('size')) || 20)
  const totalPages = Math.ceil(items.length / size)
  return { content: items.slice(index * size, (index + 1) * size), page: index, size, totalElements: items.length, totalPages, first: index === 0, last: index + 1 >= totalPages }
}
function filtered<T>(items: T[], params: URLSearchParams, text: (item: T) => string, field: (item: T) => string, filterKey: string) {
  const query = (params.get('query') ?? '').trim().toLowerCase()
  const selected = params.get(filterKey) || ''
  return items.filter(item => (!query || text(item).toLowerCase().includes(query)) && (!selected || field(item) === selected))
}
export function getGuestData(path: string, extraParams?: unknown): unknown {
  const url = new URL(path, 'http://guest.local')
  const p = url.searchParams
  if (extraParams && typeof extraParams === 'object') Object.entries(extraParams).forEach(([key, value]) => { if (value != null) p.set(key, String(value)) })
  const route = url.pathname
  if (route.startsWith('/api/v1/commercial/')) return commercialGuestData(route, p)
  if (route === '/api/v1/system/health') return { service: '模拟服务', status: 'UP', timestamp: now }
  if (route === '/api/v1/mcp/capabilities') return { planCode: 'STARTER', svip: false, desktopClient: false, agentModeAvailable: false, defaultMode: 'LIGHT', availableModes: ['LIGHT'], unavailableReason: '自主 Agent 模式仅开放给桌面客户端和企业 SVIP 用户', agentCapabilities: [], customerServiceAvailable: false, customerServiceUnavailableReason: '智能客服通道（Telegram / 飞书）仅开放给桌面客户端和企业 SVIP 用户' }
  if (route === '/api/v1/customers/metrics') return { total: 2, highIntent: 2, activeOpportunities: 2, averageScore: 89 }
  if (route === '/api/v1/customers/owners' || route === '/api/v1/leads/owners') return owners
  if (route === '/api/v1/customers') return page(filtered(customers, p, c => `${c.name} ${c.industry ?? ''} ${c.website ?? ''} ${c.primaryContact?.name ?? ''}`, c => c.stage, 'stage'), p)
  if (route === '/api/v1/leads/metrics') return { pending: 2, qualified: 0, unassigned: 1, averageScore: 78 }
  if (route === '/api/v1/leads') return page(filtered(leads, p, l => `${l.company} ${l.contactName} ${l.contactEmail ?? ''} ${l.contactPhone ?? ''}`, l => l.status, 'status'), p)
  if (route.startsWith('/api/v1/leads/')) return leads.find(l => l.id === route.split('/').at(-1)) ?? null
  if (route === '/api/v1/files') return []
  if (/\/customers\/[^/]+\/interactions\/analyses$/.test(route)) return []
  if (/\/customers\/[^/]+\/interactions$/.test(route)) {
    const customerId = route.split('/')[4]
    return page([{ id: 'demo-interaction', customerId, type: 'CHAT_IMPORT', direction: 'INBOUND', occurredAt: now, subject: '需求沟通（演示）', bodyText: '客户希望了解销售跟进和客户管理功能，并预约产品演示。', bodyPreview: '客户希望了解销售跟进和客户管理功能，并预约产品演示。', participants: ['客户', '陈默'], source: 'DEMO', createdAt: now }], p)
  }
  if (route.startsWith('/api/v1/customers/')) return customers.find(c => c.id === route.split('/').at(-1)) ?? null
  if (route === '/api/v1/follow-ups') {
    const selectedFilter = p.get('filter') ?? 'ALL'
    const dayStart = new Date(); dayStart.setHours(0, 0, 0, 0)
    const dayEnd = new Date(dayStart); dayEnd.setDate(dayEnd.getDate() + 1)
    return page(guestFollowUps.filter(task => selectedFilter === 'CLOSED' ? task.status === 'COMPLETED' : task.status !== 'COMPLETED'
      && (selectedFilter !== 'OVERDUE' || Date.parse(task.dueAt) <= Date.now())
      && (selectedFilter !== 'TODAY' || Date.parse(task.dueAt) >= dayStart.getTime() && Date.parse(task.dueAt) < dayEnd.getTime())), p)
  }
  if (route === '/api/v1/follow-ups/metrics') return { pending: 2, today: 2, overdue: 1, completed: 1 }
  if (route === '/api/v1/follow-ups/options') return { customers: customers.filter(c => c.name.includes(p.get('query') ?? '')).map(c => ({ id: c.id, name: c.name })), owners }
  if (route === '/api/v1/follow-ups/automation') return { enabled: true, inactiveDays: 7, runHour: 9, maxCustomers: 5, autoAnalyze: false, reminderMinutes: 30, version: 0, lastRun: { id: 'demo-automation', status: 'COMPLETED', createdCount: 1, agentRunId: null, errorMessage: null, createdAt: now } }
  if (route === '/api/v1/follow-ups/reminders') return { unreadCount: 2, items: guestFollowUps.filter(t => t.status === 'OPEN').map(task => ({ id: `reminder-${task.id}`, followUpId: task.id, customerName: task.customerName, title: task.recommendedAction.title, kind: Date.parse(task.dueAt) <= Date.now() ? 'OVERDUE' : 'DUE_SOON', dueAt: task.dueAt, createdAt: now })) }
  if (route.startsWith('/api/v1/follow-ups/')) return guestFollowUps.find(t => t.id === route.split('/').at(-1)) ?? null
  if (route === '/api/v1/approvals') return page([{ id: 'demo-approval', actionRequestId: 'demo-action', runId: 'demo-run', customerId: customers[0].id, customerName: customers[0].name, actionType: 'SEND_EMAIL', riskLevel: 'HIGH', actionStatus: 'PENDING', failureCode: null, failureMessage: null, status: 'PENDING', reason: '向客户发送方案需要人工确认。', preview: { action: '发送方案确认邮件', to: 'lin@example.com', subject: '方案确认', body: '您好，感谢沟通，期待与您确认方案范围。', priority: '高' }, requester: 'AI 助手', version: 0, requestedAt: now, expiresAt: null, actionCompletedAt: null }], p)
  if (route === '/api/v1/agent-runs') return page([{ id: 'demo-run', name: '客户跟进分析', triggerType: 'MCP_ASSISTANT', status: 'WAITING_APPROVAL', businessDate: now.slice(0, 10), scope: { recentDays: 30, maxCustomers: 5 }, outputSummary: { message: '已生成 1 条待审批建议。' }, totalCandidates: 2, processedCount: 2, succeededCount: 2, skippedCount: 0, failedCount: 0, pendingApprovalCount: 1, errorMessage: null, queuedAt: now, startedAt: now, completedAt: now, createdAt: now }], p)
  if (/\/agent-runs\/[^/]+\/steps$/.test(route)) return page([{ id: 'demo-step', customerId: customers[0].id, sequenceNo: 1, stepType: 'ANALYSIS', name: '分析客户需求', status: 'SUCCEEDED', inputSnapshot: {}, outputSnapshot: {}, errorMessage: null, startedAt: now, completedAt: now, durationMs: 3200 }], p)
  if (route === '/api/v1/ai/model') return { provider: 'QWEN', model: 'qwen-plus（演示）', baseUrl: '', apiKeyConfigured: false, ready: false, status: 'MISSING_API_KEY', usage: { inputTokens: 1200, outputTokens: 500, cachedInputTokens: 0, totalTokens: 1700, successfulCalls: 4, lastCalledAt: now, remainingTokens: null, remainingStatus: '演示数据', memberAllocatedTokens: 10000, memberUsedTokens: 1700, memberRemainingTokens: 8300 } }
  if (route === '/api/v1/email/settings') return { host: null, port: null, username: null, fromAddress: null, smtpAuth: true, starttlsEnabled: true, starttlsRequired: false, passwordConfigured: false, ready: false, status: 'MISSING_CONFIGURATION' }
  if (route === '/api/v1/wecom/bot') return { botId: '', secretConfigured: false, wsUrl: 'wss://openws.work.weixin.qq.com', enabled: false, autoImportLeads: true, autoImportKnowledge: true, defaultKnowledgeCategory: 'OTHER', defaultKnowledgeVisibility: 'TEAM', connectionStatus: 'DISABLED', lastConnectedAt: null, lastMessageAt: null, lastError: null, version: 0, recentImports: [] }
  if (route === '/api/v1/telegram/account') {
    return {
      configured: true,
      organizationId: 'demo-org',
      hasBotToken: true,
      botId: '7920412345',
      botUsername: 'demo_export_sales_bot',
      botDisplayName: 'Demo Export Sales Bot',
      botLink: 'https://t.me/demo_export_sales_bot',
      apiBaseUrl: 'https://api.telegram.org',
      webhookUrl: null,
      recommendedWebhookPath: '/api/public/telegram/webhook/demo-org',
      welcomeMessage: 'Hello! Thanks for reaching out. Please share your target products and quantity.',
      enabled: true,
      pollingEnabled: true,
      lastUpdateId: 202,
      lastSyncAt: now,
      lastError: null,
      version: 1,
      updatedAt: now,
    }
  }
  if (route === '/api/v1/telegram/conversations') {
    const filter = (p.get('filter') ?? 'PENDING').toUpperCase()
    const q = (p.get('query') ?? '').trim().toLowerCase()
    const items = guestTelegramConversations.filter((conv) => {
      const matchFilter = filter === 'ALL'
        || (filter === 'PENDING' && (conv.status === 'OPEN' || conv.status === 'UNMATCHED'))
        || (filter === 'UNMATCHED' && conv.customerId === null)
        || (filter === 'REPLIED' && conv.status === 'REPLIED')
      const matchQuery = !q || `${conv.displayName} ${conv.username ?? ''} ${conv.customerName ?? ''} ${conv.lastMessagePreview ?? ''}`.toLowerCase().includes(q)
      return matchFilter && matchQuery
    })
    return page(items, p)
  }
  const tgMessages = route.match(/^\/api\/v1\/telegram\/conversations\/([^/]+)\/messages$/)
  if (tgMessages) return guestTelegramMessages[tgMessages[1]] ?? []
  if (route === '/api/v1/feishu/account') {
    return {
      configured: true,
      organizationId: 'demo-org',
      appId: 'cli_demo_feishu_app',
      hasAppSecret: true,
      hasVerificationToken: true,
      hasEncryptKey: false,
      apiBaseUrl: 'https://open.feishu.cn',
      botOpenId: 'ou_demo_bot',
      botName: 'AI 销售客服助手（演示）',
      recommendedWebhookPath: '/api/public/feishu/webhook/demo-org',
      enabled: true,
      lastEventAt: now,
      lastError: null,
      version: 1,
      updatedAt: now,
    }
  }
  if (route === '/api/v1/feishu/conversations') {
    const filter = (p.get('filter') ?? 'PENDING').toUpperCase()
    const q = (p.get('query') ?? '').trim().toLowerCase()
    const items = guestFeishuConversations.filter((conv) => {
      const matchFilter = filter === 'ALL'
        || (filter === 'PENDING' && (conv.status === 'OPEN' || conv.status === 'UNMATCHED'))
        || (filter === 'UNMATCHED' && conv.customerId === null)
        || (filter === 'REPLIED' && conv.status === 'REPLIED')
      const matchQuery = !q || `${conv.displayName} ${conv.customerName ?? ''} ${conv.lastMessagePreview ?? ''}`.toLowerCase().includes(q)
      return matchFilter && matchQuery
    })
    return page(items, p)
  }
  const fsMessages = route.match(/^\/api\/v1\/feishu\/conversations\/([^/]+)\/messages$/)
  if (fsMessages) return guestFeishuMessages[fsMessages[1]] ?? []
  if (route === '/api/v1/mail/account') return { host: 'imap.example.com', port: 993, username: 'sales@example.com', ssl: true, folder: 'INBOX', enabled: true, passwordConfigured: false, version: -1, lastSyncAt: now, lastError: null, syncing: false }
  if (route === '/api/v1/mail/messages') return page(guestMail.filter(m => p.get('filter') === 'ALL' || p.get('filter') === 'PENDING' && m.status === 'RECEIVED' || p.get('filter') === 'UNMATCHED' && m.status === 'UNMATCHED' || p.get('filter') === 'SENT' && m.direction === 'OUTBOUND' || p.get('filter') === 'CLOSED' && ['REPLIED', 'HANDLED'].includes(m.status)), p)
  const mail = route.match(/^\/api\/v1\/mail\/messages\/([^/]+)(\/thread)?$/)
  if (mail) { const message = guestMail.find(m => m.id === mail[1]); return mail[2] ? guestMail.filter(m => m.threadId === message?.threadId) : message ?? null }
  if (route === '/api/v1/knowledge/documents') return page(filtered(guestDocuments, p, d => `${d.title} ${d.filename}`, d => d.category, 'category'), p)
  const knowledge = route.match(/^\/api\/v1\/knowledge\/documents\/([^/]+)(?:\/(chunks|file))?$/)
  if (knowledge) {
    const doc = guestDocuments.find(d => d.id === knowledge[1])
    if (!doc) throw new Error('演示资料不存在')
    if (knowledge[2] === 'file') return new Blob([guestTexts[doc.id]], { type: 'text/plain;charset=utf-8' })
    if (knowledge[2] === 'chunks') return page([{ id: `chunk-${doc.id}`, documentId: doc.id, chunkIndex: 0, pageNumber: null, title: doc.title, content: guestTexts[doc.id], revision: 1 }], p)
    return doc
  }
  throw new Error('游客模式暂不提供此演示数据')
}

export function guestKnowledgeAnswer(question: string, documentId?: string): KnowledgeAnswer {
  const eligible = guestDocuments.filter(doc => !documentId || doc.id === documentId)
  const match = eligible.find(doc => /报价|折扣|审批/.test(question) && doc.category === 'POLICY')
    ?? eligible.find(doc => /产品|功能|演示/.test(question) && doc.category === 'PRODUCT')
  if (!match) return { content: '演示资料中没有找到相关内容，请尝试询问报价审批或产品功能。', sources: [], usage: null }
  const excerpt = guestTexts[match.id]
  return { content: `演示回答：${excerpt} [资料 1]`, usage: null, sources: [{ id: `chunk-${match.id}`, documentId: match.id, title: match.title, chunkIndex: 0, pageNumber: null, excerpt, score: 1, revision: 1 }] }
}
