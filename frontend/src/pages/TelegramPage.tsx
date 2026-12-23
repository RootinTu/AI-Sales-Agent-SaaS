import {
  ArrowBendUpLeft,
  ArrowClockwise,
  Check,
  Copy,
  GearSix,
  LinkSimple,
  MagnifyingGlass,
  PaperPlaneTilt,
  Sparkle,
  TelegramLogo,
  UserPlus,
  UsersThree,
  X,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { getCustomers } from '../api/customers-api'
import { useCustomerServiceEvents } from '../api/customer-service-events'
import {
  analyzeTelegramConversation,
  createLeadFromTelegram,
  draftTelegramReply,
  getTelegramAccount,
  getTelegramConversations,
  getTelegramMessages,
  linkTelegramCustomer,
  sendTelegramMessage,
  syncTelegramUpdates,
  type TelegramAnalysis,
  type TelegramConversation,
  type TelegramMessage,
} from '../api/telegram-api'
import { useIsGuest } from '../auth/use-auth'
import { useCustomerServiceAccess } from '../components/messaging/use-customer-service-access'
import { EmojiPickerButton } from '../components/messaging/EmojiPickerButton'
import './telegram.css'

const FILTER_OPTIONS = [
  { key: 'ALL', label: '全部' },
  { key: 'PENDING', label: '待回复' },
  { key: 'UNMATCHED', label: '陌生询盘' },
  { key: 'REPLIED', label: '已回复' },
] as const

const LANGUAGE_OPTIONS = [
  { value: 'AUTO', label: '自动匹配买家语种' },
  { value: 'EN', label: '英语 (English)' },
  { value: 'ZH', label: '简体中文' },
  { value: 'RU', label: '俄语 (Русский)' },
  { value: 'ES', label: '西班牙语 (Español)' },
  { value: 'DE', label: '德语 (Deutsch)' },
  { value: 'FR', label: '法语 (Français)' },
  { value: 'AR', label: '阿拉伯语 (العربية)' },
  { value: 'JA', label: '日语 (日本語)' },
  { value: 'PT', label: '葡萄牙语 (Português)' },
]

function formatShortTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value))
}

function intentLabel(level: string) {
  if (level === 'HIGH') return '高意向'
  if (level === 'LOW') return '低意向'
  return '中意向'
}

function isGroupConversation(conv: TelegramConversation) {
  return conv.chatType === 'GROUP' || conv.chatType === 'SUPERGROUP'
}

function isMeaningfulLeadSnippet(text?: string | null, messageType?: string | null) {
  if (!text) return false
  if (messageType?.toUpperCase() === 'STICKER') return false
  const cleaned = text.replace(/\[(?:贴纸表情|收到一个表情包|表情包|表情)\]/g, '').trim()
  if (!cleaned || cleaned.startsWith('/')) return false
  return /[\p{L}\p{N}]/u.test(cleaned)
}

function resolveInboundSpeaker(msg: TelegramMessage, conv: TelegramConversation) {
  return msg.senderDisplayName
    || (msg.senderUsername ? `@${msg.senderUsername}` : null)
    || conv.displayName
}

export function TelegramPage({ embedded = false }: { embedded?: boolean } = {}) {
  const isGuest = useIsGuest()
  const csAccess = useCustomerServiceAccess()
  const actionsDisabled = isGuest || !csAccess.available
  const queryClient = useQueryClient()
  const [filter, setFilter] = useState<string>('ALL')
  const [search, setSearch] = useState('')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [pinnedConversation, setPinnedConversation] = useState<TelegramConversation | null>(null)
  const [notice, setNotice] = useState<{ text: string; isError?: boolean } | null>(null)
  const [copiedBotLink, setCopiedBotLink] = useState(false)

  // AI 草稿 & 回复状态
  const [targetLanguage, setTargetLanguage] = useState('AUTO')
  const [extraInstruction, setExtraInstruction] = useState('')
  const [useKnowledgeBase, setUseKnowledgeBase] = useState(true)
  const [replyText, setReplyText] = useState('')
  const [replyToMessage, setReplyToMessage] = useState<TelegramMessage | null>(null)
  const [draftSources, setDraftSources] = useState<string[]>([])
  const [analysesByConv, setAnalysesByConv] = useState<Record<string, TelegramAnalysis>>({})

  // 弹窗状态
  const [leadModalOpen, setLeadModalOpen] = useState(false)
  const [leadCompany, setLeadCompany] = useState('')
  const [leadContactName, setLeadContactName] = useState('')
  const [leadIndustry, setLeadIndustry] = useState('')
  const [leadEmail, setLeadEmail] = useState('')
  const [leadPhone, setLeadPhone] = useState('')
  const [leadNextAction, setLeadNextAction] = useState('')

  const [linkModalOpen, setLinkModalOpen] = useState(false)
  const [customerSearch, setCustomerSearch] = useState('')

  const messagesContainerRef = useRef<HTMLDivElement>(null)

  const activeIdRef = useRef<string | null>(null)
  const { connected: sseConnected } = useCustomerServiceEvents({
    enabled: csAccess.available,
    channel: 'TELEGRAM',
    onMessage: (event) => {
      void queryClient.invalidateQueries({ queryKey: ['telegram-conversations'] })
      const currentActiveId = activeIdRef.current
      if (currentActiveId && (!event.conversationId || event.conversationId === currentActiveId)) {
        void queryClient.invalidateQueries({ queryKey: ['telegram-messages', currentActiveId] })
      }
    },
  })

  const accountQuery = useQuery({
    queryKey: ['telegram-account'],
    queryFn: getTelegramAccount,
    enabled: csAccess.available,
  })

  const conversationsQuery = useQuery({
    queryKey: ['telegram-conversations', filter, search],
    queryFn: () => getTelegramConversations(filter, search, 0, 40),
    enabled: csAccess.available,
    refetchInterval: csAccess.available ? (sseConnected ? 60_000 : 15_000) : false,
  })

  const conversations = conversationsQuery.data?.content ?? []
  const activeConversation: TelegramConversation | null =
    conversations.find((item) => item.id === selectedId)
    ?? (pinnedConversation && pinnedConversation.id === selectedId ? pinnedConversation : null)
    ?? conversations[0]
    ?? null
  const activeId = activeConversation?.id ?? null

  useEffect(() => {
    activeIdRef.current = activeId
  }, [activeId])

  const messagesQuery = useQuery({
    queryKey: ['telegram-messages', activeId],
    queryFn: () => getTelegramMessages(activeId!),
    enabled: csAccess.available && Boolean(activeId),
    refetchInterval: csAccess.available ? (sseConnected ? 60_000 : 15_000) : false,
  })

  const customersQuery = useQuery({
    queryKey: ['telegram-link-customers', customerSearch],
    queryFn: () => getCustomers({ query: customerSearch, page: 0, size: 15 }),
    enabled: linkModalOpen,
  })

  useEffect(() => {
    // 仅滚动消息列表容器内部，严禁调用 scrollIntoView() 拉动外层页面容器导致智能客服顶部被裁切
    const container = messagesContainerRef.current
    if (container) {
      container.scrollTop = container.scrollHeight
    }
  }, [messagesQuery.data?.length, activeId])

  const syncMutation = useMutation({
    mutationFn: syncTelegramUpdates,
    onSuccess: (res) => {
      setNotice({ text: res.message })
      void queryClient.invalidateQueries({ queryKey: ['telegram-conversations'] })
      if (activeId) void queryClient.invalidateQueries({ queryKey: ['telegram-messages', activeId] })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const analyzeMutation = useMutation({
    mutationFn: (conversationId: string) => analyzeTelegramConversation(conversationId),
    onSuccess: (result, conversationId) => {
      setAnalysesByConv((prev) => ({ ...prev, [conversationId]: result }))
      setNotice({ text: `AI 意图分析完成（${result.model}）` })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const draftMutation = useMutation({
    mutationFn: ({ conversationId, lang, replyToTelegramMessageId }: { conversationId: string; lang: string; replyToTelegramMessageId?: number | null }) =>
      draftTelegramReply(conversationId, {
        targetLanguage: lang,
        extraInstruction: extraInstruction.trim() || undefined,
        useKnowledgeBase,
        replyToTelegramMessageId: replyToTelegramMessageId ?? undefined,
      }),
    onSuccess: (result) => {
      setReplyText(result.draft)
      setDraftSources(result.knowledgeSources ?? [])
      setNotice({ text: `已按 ${result.language} 起草外贸回复，请核对内容后发送。` })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const sendMutation = useMutation({
    mutationFn: ({ conversationId, text, replyToTelegramMessageId }: { conversationId: string; text: string; replyToTelegramMessageId?: number | null }) =>
      sendTelegramMessage(conversationId, text, replyToTelegramMessageId),
    onSuccess: (sent, variables) => {
      if (activeConversation && activeConversation.id === variables.conversationId) {
        setSelectedId(activeConversation.id)
        setPinnedConversation({
          ...activeConversation,
          status: 'REPLIED',
          unreadCount: 0,
          lastMessageAt: sent.occurredAt || activeConversation.lastMessageAt,
          lastMessagePreview: variables.text.slice(0, 160),
        })
      }
      setReplyText('')
      setReplyToMessage(null)
      setDraftSources([])
      setNotice({ text: '回复已发送至客户 Telegram。' })
      void queryClient.invalidateQueries({ queryKey: ['telegram-messages', variables.conversationId] })
      void queryClient.invalidateQueries({ queryKey: ['telegram-conversations'] })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const createLeadMutation = useMutation({
    mutationFn: ({ conversationId }: { conversationId: string }) =>
      createLeadFromTelegram(conversationId, {
        company: leadCompany.trim(),
        contactName: leadContactName.trim(),
        industry: leadIndustry.trim() || undefined,
        contactEmail: leadEmail.trim() || undefined,
        contactPhone: leadPhone.trim() || undefined,
        nextAction: leadNextAction.trim() || undefined,
      }),
    onSuccess: (updated) => {
      setSelectedId(updated.id)
      setPinnedConversation(updated)
      setLeadModalOpen(false)
      setNotice({ text: `已一键创建线索并关联客户「${updated.customerName ?? leadCompany}」，历史聊天已同步至客户档案。` })
      void queryClient.invalidateQueries({ queryKey: ['telegram-conversations'] })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const linkMutation = useMutation({
    mutationFn: ({ conversationId, customerId }: { conversationId: string; customerId: string }) =>
      linkTelegramCustomer(conversationId, customerId),
    onSuccess: (updated) => {
      setSelectedId(updated.id)
      setPinnedConversation(updated)
      setLinkModalOpen(false)
      setNotice({ text: `已关联客户「${updated.customerName ?? ''}」，历史聊天已回填至客户互动记录。` })
      void queryClient.invalidateQueries({ queryKey: ['telegram-conversations'] })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  function openCreateLeadModal(conv: TelegramConversation) {
    setLeadCompany(conv.username ? `${conv.displayName} (@${conv.username})` : conv.displayName)
    setLeadContactName(conv.displayName)
    setLeadIndustry('')
    setLeadEmail('')
    setLeadPhone('')
    const latestSubstantive = [...messages]
      .reverse()
      .find((m) => m.direction === 'INBOUND' && isMeaningfulLeadSnippet(m.bodyText, m.messageType))
    const snippet = latestSubstantive?.bodyText
      ?? (isMeaningfulLeadSnippet(conv.lastMessagePreview) ? conv.lastMessagePreview : null)
    setLeadNextAction(snippet ? `跟进询盘：${snippet.slice(0, 80)}` : '跟进 Telegram 外贸询盘')
    setLeadModalOpen(true)
  }

  function handleSelectConversation(conv: TelegramConversation) {
    setSelectedId(conv.id)
    setPinnedConversation(conv)
    setReplyText('')
    setReplyToMessage(null)
    setDraftSources([])
  }

  function handleFilterChange(nextFilter: string) {
    setFilter(nextFilter)
    setPinnedConversation(null)
  }

  function handleSendSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!activeId || !replyText.trim() || actionsDisabled) return
    sendMutation.mutate({
      conversationId: activeId,
      text: replyText.trim(),
      replyToTelegramMessageId: replyToMessage?.telegramMessageId ?? null,
    })
  }

  async function handleCopyBotLink() {
    const link = accountQuery.data?.botLink
    if (!link) return
    try {
      await navigator.clipboard.writeText(link)
      setCopiedBotLink(true)
      window.setTimeout(() => setCopiedBotLink(false), 1800)
    } catch {
      // 忽略剪贴板受限环境
    }
  }

  const activeAnalysis = activeId ? analysesByConv[activeId] : undefined
  const messages = messagesQuery.data ?? []
  const messageByTelegramId = new Map<number, TelegramMessage>()
  for (const item of messages) {
    if (item.telegramMessageId != null) {
      messageByTelegramId.set(item.telegramMessageId, item)
    }
  }
  const activeIsGroup = activeConversation ? isGroupConversation(activeConversation) : false

  return (
    <section className="module-page telegram-page">
      <header className="page-heading module-heading">
        <div>
          <p className="eyebrow">海外买家即时沟通</p>
          <h1 style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <TelegramLogo size={24} weight="duotone" color="#0284c7" />
            Telegram 客户工作台
          </h1>
          <p>统一接待来自 Telegram Bot 的海外买家询盘，支持一键建线索、AI 意向分析、多语种起草与人工核对直发。</p>
        </div>

        <div className="tg-header-actions">
          {accountQuery.data?.botLink ? (
            <button type="button" className="tg-bot-pill" onClick={() => void handleCopyBotLink()} title="复制海外买家直达链接">
              {copiedBotLink ? <Check size={14} /> : <Copy size={14} />}
              <span>{copiedBotLink ? '已复制获客链接' : accountQuery.data.botLink}</span>
            </button>
          ) : null}
          <button
            type="button"
            className="button button-secondary"
            disabled={actionsDisabled || syncMutation.isPending}
            onClick={() => syncMutation.mutate()}
          >
            <ArrowClockwise size={15} />
            {syncMutation.isPending ? '同步中…' : '同步消息'}
          </button>
          <Link className="button button-secondary" to="/app/settings?section=telegram">
            <GearSix size={15} />Bot 配置
          </Link>
        </div>
      </header>

      {csAccess.isLocked && !embedded ? (
        <div className="entitlement-preview-banner" role="status">
          <span className="entitlement-preview-badge">预览模式</span>
          <span><strong>当前团队（{csAccess.planCode}）暂未开通「智能客服」权限</strong> · 升级企业 SVIP 后可使用完整功能</span>
        </div>
      ) : null}

      {notice ? (
        <div className={`tg-notice${notice.isError ? ' is-error' : ''}`} role="status">
          <span>{notice.text}</span>
          <button type="button" onClick={() => setNotice(null)} aria-label="关闭提示">关闭</button>
        </div>
      ) : null}

      <div className="tg-workspace">
        <aside className="tg-list-pane" aria-label="Telegram 会话列表">
          <div className="tg-list-top">
            <div className="tg-filter-tabs" role="tablist" aria-label="会话筛选">
              {FILTER_OPTIONS.map((item) => (
                <button
                  key={item.key}
                  type="button"
                  role="tab"
                  aria-selected={filter === item.key}
                  className={`tg-filter-tab${filter === item.key ? ' is-active' : ''}`}
                  onClick={() => handleFilterChange(item.key)}
                >
                  {item.label}
                </button>
              ))}
            </div>
            <label className="tg-search-box">
              <MagnifyingGlass size={15} aria-hidden />
              <input
                type="search"
                aria-label="搜索 Telegram 会话"
                value={search}
                onChange={(event) => setSearch(event.target.value)}
                placeholder="搜买家姓名、@用户名、消息内容"
              />
            </label>
          </div>

          <div className="tg-conv-list">
            {csAccess.available && conversationsQuery.isPending ? (
              <div className="tg-empty-state"><p>正在加载 Telegram 会话…</p></div>
            ) : conversations.length === 0 ? (
              <div className="tg-empty-state">
                <TelegramLogo size={30} color="#94a3b8" />
                <h3>{csAccess.isLocked ? '当前团队未开通智能客服' : '暂无会话'}</h3>
                <p>
                  {csAccess.isLocked
                    ? '升级企业 SVIP 套餐后，海外买家向 Telegram Bot 发送的消息将实时出现在此列表。'
                    : accountQuery.data?.configured
                      ? '分享你的 t.me 机器人链接给客户，或点击右上角「同步消息」拉取新询盘。'
                      : '尚未配置 Telegram Bot，点击右上角「Bot 配置」用 30 秒免费接入。'}
                </p>
              </div>
            ) : (
              conversations.map((conv) => {
                const group = isGroupConversation(conv)
                return (
                  <button
                    key={conv.id}
                    type="button"
                    className={`tg-conv-item${conv.id === activeId ? ' is-active' : ''}`}
                    onClick={() => handleSelectConversation(conv)}
                  >
                    <span className={`tg-avatar${group ? ' is-group' : ''}`}>
                      {group ? <UsersThree size={18} weight="duotone" /> : (conv.displayName || 'T').slice(0, 1).toUpperCase()}
                    </span>
                    <div className="tg-conv-body">
                      <div className="tg-conv-row">
                        <span className="tg-conv-name">{conv.displayName}</span>
                        <span className="tg-conv-time">{formatShortTime(conv.lastMessageAt)}</span>
                      </div>
                      <span className="tg-conv-preview">{conv.lastMessagePreview || '（无文本预览）'}</span>
                      <div className="tg-conv-tags">
                        {group ? <span className="tg-tag tg-tag-group">群聊</span> : null}
                        {conv.languageCode ? (
                          <span className="tg-tag tg-tag-lang">{conv.languageCode.toUpperCase()}</span>
                        ) : null}
                        {conv.customerName ? (
                          <span className="tg-tag tg-tag-linked">{conv.customerName}</span>
                        ) : (
                          <span className="tg-tag tg-tag-unmatched">陌生询盘</span>
                        )}
                        {conv.status === 'REPLIED' ? (
                          <span className="tg-tag tg-tag-replied">已回复</span>
                        ) : (
                          <span className="tg-tag tg-tag-pending">待回复</span>
                        )}
                        {conv.unreadCount > 0 ? (
                          <span className="tg-unread-dot">{conv.unreadCount}</span>
                        ) : null}
                      </div>
                    </div>
                  </button>
                )
              })
            )}
          </div>
        </aside>

        <section className="tg-chat-pane" aria-label="Telegram 对话详情">
          {!activeConversation ? (
            <div className="tg-empty-state">
              <TelegramLogo size={42} weight="duotone" color="#0284c7" />
              <h3>选择左侧买家会话开始接待</h3>
              <p>海外买家向你的 Telegram Bot 发送消息后会自动出现在左侧列表，无需审批队列阻断，可结合 AI 起草多语种回复并确认直发。</p>
            </div>
          ) : (
            <>
              <div className="tg-chat-header">
                <div className="tg-buyer-meta">
                  <span className={`tg-avatar${activeIsGroup ? ' is-group' : ''}`}>
                    {activeIsGroup ? <UsersThree size={18} weight="duotone" /> : (activeConversation.displayName || 'T').slice(0, 1).toUpperCase()}
                  </span>
                  <div>
                    <h2>{activeConversation.displayName}</h2>
                    <div className="tg-buyer-sub">
                      {activeIsGroup ? <span className="tg-tag tg-tag-group">群聊</span> : null}
                      {activeConversation.username ? <span>@{activeConversation.username}</span> : <span>chat:{activeConversation.chatId}</span>}
                      {activeConversation.languageCode ? <span className="tg-tag tg-tag-lang">客户端语种：{activeConversation.languageCode.toUpperCase()}</span> : null}
                      {activeConversation.customerName ? (
                        <span className="tg-tag tg-tag-linked">已关联：{activeConversation.customerName}</span>
                      ) : (
                        <span className="tg-tag tg-tag-unmatched">未建档陌生询盘</span>
                      )}
                    </div>
                  </div>
                </div>

                <div className="tg-chat-actions">
                  {!activeConversation.customerId ? (
                    <>
                      <button
                        type="button"
                        className="button button-secondary"
                        disabled={actionsDisabled}
                        onClick={() => openCreateLeadModal(activeConversation)}
                      >
                        <UserPlus size={15} />一键建线索
                      </button>
                      <button
                        type="button"
                        className="button button-secondary"
                        disabled={actionsDisabled}
                        onClick={() => { setCustomerSearch(''); setLinkModalOpen(true) }}
                      >
                        <LinkSimple size={15} />关联客户
                      </button>
                    </>
                  ) : null}
                  <button
                    type="button"
                    className="button button-secondary"
                    disabled={actionsDisabled || analyzeMutation.isPending}
                    onClick={() => analyzeMutation.mutate(activeConversation.id)}
                  >
                    <Sparkle size={15} />
                    {analyzeMutation.isPending ? '分析中…' : 'AI 分析意图'}
                  </button>
                </div>
              </div>

              {activeAnalysis ? (
                <div className="tg-analysis-card" role="region" aria-label="AI 意向分析结果">
                  <div className="tg-analysis-head">
                    <strong>
                      <Sparkle size={15} weight="fill" />
                      AI 意向分析 · {intentLabel(activeAnalysis.intentLevel)} · 推荐语种 {activeAnalysis.suggestedLanguage}
                    </strong>
                    <button
                      type="button"
                      className="button button-secondary"
                      style={{ padding: '4px 10px', fontSize: 12 }}
                      disabled={actionsDisabled || draftMutation.isPending}
                      onClick={() => {
                        setTargetLanguage(activeAnalysis.suggestedLanguage)
                        draftMutation.mutate({
                          conversationId: activeConversation.id,
                          lang: activeAnalysis.suggestedLanguage,
                          replyToTelegramMessageId: replyToMessage?.telegramMessageId ?? null,
                        })
                      }}
                    >
                      按 {activeAnalysis.suggestedLanguage} 起草回复
                    </button>
                  </div>
                  <div>{activeAnalysis.summary}</div>
                  {activeAnalysis.keySignals.length > 0 ? (
                    <div className="tg-analysis-chips">
                      {activeAnalysis.keySignals.map((sig, idx) => (
                        <span key={idx} className="tg-analysis-chip">信号：{sig}</span>
                      ))}
                    </div>
                  ) : null}
                  <div style={{ color: '#475569' }}>
                    <strong>建议下一步：</strong>{activeAnalysis.nextAction}
                  </div>
                </div>
              ) : null}

              <div className="tg-messages" ref={messagesContainerRef}>
                {messagesQuery.isPending ? (
                  <div className="tg-empty-state"><p>正在读取聊天记录…</p></div>
                ) : messages.length === 0 ? (
                  <div className="tg-empty-state"><p>暂无消息记录</p></div>
                ) : (
                  messages.map((msg) => {
                    const isInbound = msg.direction === 'INBOUND'
                    const isFailed = msg.deliveryStatus === 'FAILED'
                    const speakerName = isInbound
                      ? resolveInboundSpeaker(msg, activeConversation)
                      : (msg.senderMemberName || '我方')
                    const quoted = msg.replyToTelegramMessageId != null
                      ? messageByTelegramId.get(msg.replyToTelegramMessageId)
                      : undefined
                    return (
                      <div
                        key={msg.id}
                        className={`tg-bubble-row ${isInbound ? 'is-inbound' : 'is-outbound'}${isFailed ? ' is-failed' : ''}`}
                      >
                        {isInbound && activeIsGroup ? (
                          <div className="tg-speaker-label">
                            {speakerName}
                            {msg.senderUsername ? <span>@{msg.senderUsername}</span> : null}
                          </div>
                        ) : null}
                        <div className="tg-bubble">
                          {quoted ? (
                            <div className="tg-quoted-in-bubble">
                              <strong>
                                ↩ 回复 {quoted.direction === 'INBOUND' ? resolveInboundSpeaker(quoted, activeConversation) : (quoted.senderMemberName || '我方')}
                              </strong>
                              <div>{quoted.bodyText.length > 90 ? `${quoted.bodyText.slice(0, 90)}…` : quoted.bodyText}</div>
                            </div>
                          ) : null}
                          {msg.bodyText}
                        </div>
                        <div className="tg-bubble-meta">
                          <span>{speakerName}</span>
                          <span>·</span>
                          <span>{formatShortTime(msg.occurredAt)}</span>
                          {!isInbound ? (
                            <>
                              <span>·</span>
                              <span>{msg.deliveryStatus === 'SENT' ? '已送达' : msg.deliveryStatus === 'SENDING' ? '发送中…' : msg.deliveryStatus === 'FAILED' ? '发送失败' : msg.deliveryStatus}</span>
                            </>
                          ) : null}
                          {msg.telegramMessageId != null && !actionsDisabled ? (
                            <button
                              type="button"
                              className="tg-reply-btn"
                              onClick={() => setReplyToMessage(msg)}
                              title="在 Telegram 中引用回复这条消息"
                            >
                              <ArrowBendUpLeft size={12} />引用回复
                            </button>
                          ) : null}
                        </div>
                        {msg.errorMessage ? <div className="tg-bubble-error">{msg.errorMessage}</div> : null}
                      </div>
                    )
                  })
                )}
              </div>

              <form className="tg-composer" onSubmit={handleSendSubmit}>
                <div className="tg-ai-bar">
                  <select
                    aria-label="回复目标语种"
                    value={targetLanguage}
                    disabled={actionsDisabled || draftMutation.isPending}
                    onChange={(event) => setTargetLanguage(event.target.value)}
                  >
                    {LANGUAGE_OPTIONS.map((opt) => (
                      <option key={opt.value} value={opt.value}>{opt.label}</option>
                    ))}
                  </select>
                  <input
                    type="text"
                    aria-label="给 AI 的补充指令"
                    value={extraInstruction}
                    disabled={actionsDisabled || draftMutation.isPending}
                    onChange={(event) => setExtraInstruction(event.target.value)}
                    placeholder="补充报价/MOQ/交期要点，例如：FOB 宁波 $820，MOQ 100，支持 CE 认证"
                  />
                  <label className="tg-kb-toggle">
                    <input
                      type="checkbox"
                      checked={useKnowledgeBase}
                      disabled={actionsDisabled || draftMutation.isPending}
                      onChange={(event) => setUseKnowledgeBase(event.target.checked)}
                    />
                    <span>参考知识库</span>
                  </label>
                  <button
                    type="button"
                    className="button button-secondary"
                    disabled={actionsDisabled || draftMutation.isPending}
                    onClick={() => draftMutation.mutate({
                      conversationId: activeConversation.id,
                      lang: targetLanguage,
                      replyToTelegramMessageId: replyToMessage?.telegramMessageId ?? null,
                    })}
                  >
                    <Sparkle size={15} />
                    {draftMutation.isPending ? 'AI 起草中…' : 'AI 起草回复'}
                  </button>
                </div>

                {replyToMessage ? (
                  <div className="tg-reply-bar" role="status">
                    <div className="tg-reply-bar-copy">
                      <strong>
                        正在引用回复 {replyToMessage.direction === 'INBOUND' ? resolveInboundSpeaker(replyToMessage, activeConversation) : (replyToMessage.senderMemberName || '我方')}：
                      </strong>
                      <span>{replyToMessage.bodyText}</span>
                    </div>
                    <button
                      type="button"
                      onClick={() => setReplyToMessage(null)}
                      aria-label="取消引用回复"
                    >
                      <X size={14} />
                    </button>
                  </div>
                ) : null}

                {draftSources.length > 0 ? (
                  <div className="tg-kb-sources">
                    已参考企业知识库：{draftSources.join('、')}
                  </div>
                ) : null}

                <div className="tg-composer-input-row">
                  <EmojiPickerButton
                    disabled={actionsDisabled || sendMutation.isPending}
                    onSelect={(emoji) => setReplyText((prev) => `${prev}${emoji}`)}
                  />
                  <textarea
                    aria-label="Telegram 回复内容"
                    value={replyText}
                    disabled={actionsDisabled || sendMutation.isPending}
                    onChange={(event) => setReplyText(event.target.value)}
                    onKeyDown={(event) => {
                      if ((event.ctrlKey || event.metaKey) && event.key === 'Enter' && replyText.trim() && !actionsDisabled) {
                        event.preventDefault()
                        sendMutation.mutate({
                          conversationId: activeConversation.id,
                          text: replyText.trim(),
                          replyToTelegramMessageId: replyToMessage?.telegramMessageId ?? null,
                        })
                      }
                    }}
                    placeholder={isGuest
                      ? '游客模式下仅供预览演示，登录后可直接回复海外客户'
                      : !csAccess.available
                        ? '当前团队暂未开通智能客服权限，升级企业 SVIP 后即可回复海外客户'
                        : '输入回复内容，或先点上方「AI 起草回复」修改后确认发送（Ctrl+Enter 快捷发送）'}
                  />
                  <button
                    type="submit"
                    className="button button-primary"
                    disabled={actionsDisabled || !replyText.trim() || sendMutation.isPending}
                  >
                    <PaperPlaneTilt size={16} />
                    {sendMutation.isPending ? '发送中…' : '发送给客户'}
                  </button>
                </div>
              </form>
            </>
          )}
        </section>
      </div>

      {leadModalOpen && activeConversation ? (
        <div className="tg-modal-backdrop" role="dialog" aria-modal="true" aria-label="一键从 Telegram 询盘建线索">
          <form
            className="tg-modal"
            onSubmit={(event) => {
              event.preventDefault()
              if (!leadCompany.trim() || !leadContactName.trim()) return
              createLeadMutation.mutate({ conversationId: activeConversation.id })
            }}
          >
            <div className="tg-modal-head">
              <h3>一键建线索并关联会话</h3>
              <button type="button" className="icon-button" onClick={() => setLeadModalOpen(false)} aria-label="关闭弹窗">
                <X size={18} />
              </button>
            </div>
            <div className="tg-modal-grid">
              <label className="is-full">
                <span>公司 / 买家名称 *</span>
                <input
                  aria-label="公司或买家名称"
                  required
                  value={leadCompany}
                  onChange={(event) => setLeadCompany(event.target.value)}
                />
              </label>
              <label>
                <span>联系人姓名 *</span>
                <input
                  aria-label="联系人姓名"
                  required
                  value={leadContactName}
                  onChange={(event) => setLeadContactName(event.target.value)}
                />
              </label>
              <label>
                <span>行业</span>
                <input
                  aria-label="行业"
                  value={leadIndustry}
                  onChange={(event) => setLeadIndustry(event.target.value)}
                  placeholder="例如：光伏新能源 / 机械设备"
                />
              </label>
              <label>
                <span>客户邮箱（可选）</span>
                <input
                  aria-label="客户邮箱"
                  type="email"
                  value={leadEmail}
                  onChange={(event) => setLeadEmail(event.target.value)}
                />
              </label>
              <label>
                <span>客户电话（可选）</span>
                <input
                  aria-label="客户电话"
                  value={leadPhone}
                  onChange={(event) => setLeadPhone(event.target.value)}
                />
              </label>
              <label className="is-full">
                <span>下一步跟进动作</span>
                <input
                  aria-label="下一步跟进动作"
                  value={leadNextAction}
                  onChange={(event) => setLeadNextAction(event.target.value)}
                />
              </label>
            </div>
            <div className="tg-modal-actions">
              <button type="button" className="button button-secondary" onClick={() => setLeadModalOpen(false)}>取消</button>
              <button type="submit" className="button button-primary" disabled={createLeadMutation.isPending}>
                {createLeadMutation.isPending ? '创建中…' : '创建并关联'}
              </button>
            </div>
          </form>
        </div>
      ) : null}

      {linkModalOpen && activeConversation ? (
        <div className="tg-modal-backdrop" role="dialog" aria-modal="true" aria-label="关联已有客户">
          <div className="tg-modal">
            <div className="tg-modal-head">
              <h3>关联已有客户档案</h3>
              <button type="button" className="icon-button" onClick={() => setLinkModalOpen(false)} aria-label="关闭弹窗">
                <X size={18} />
              </button>
            </div>
            <label className="tg-search-box">
              <MagnifyingGlass size={15} aria-hidden />
              <input
                type="search"
                aria-label="搜索已有客户"
                value={customerSearch}
                onChange={(event) => setCustomerSearch(event.target.value)}
                placeholder="输入客户名称或联系人关键词"
              />
            </label>
            <div className="tg-customer-pick-list">
              {customersQuery.isPending ? (
                <p style={{ fontSize: 12.5, color: 'var(--muted)' }}>正在搜索客户…</p>
              ) : (customersQuery.data?.content ?? []).length === 0 ? (
                <p style={{ fontSize: 12.5, color: 'var(--muted)' }}>未找到匹配客户，可直接使用「一键建线索」。</p>
              ) : (
                (customersQuery.data?.content ?? []).map((customer) => (
                  <button
                    key={customer.id}
                    type="button"
                    className="tg-customer-pick-item"
                    disabled={linkMutation.isPending}
                    onClick={() => linkMutation.mutate({ conversationId: activeConversation.id, customerId: customer.id })}
                  >
                    <div>
                      <strong>{customer.name}</strong>
                      <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                        {customer.primaryContact?.name || '未填联系人'} · {customer.industry || '未填行业'}
                      </div>
                    </div>
                    <span className="tg-tag tg-tag-lang">关联</span>
                  </button>
                ))
              )}
            </div>
            <div className="tg-modal-actions">
              <button type="button" className="button button-secondary" onClick={() => setLinkModalOpen(false)}>关闭</button>
            </div>
          </div>
        </div>
      ) : null}
    </section>
  )
}
