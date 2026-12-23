import {
  ArrowBendUpLeft,
  ArrowClockwise,
  ChatsCircle,
  GearSix,
  LinkSimple,
  MagnifyingGlass,
  PaperPlaneTilt,
  Sparkle,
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
  analyzeFeishuConversation,
  createLeadFromFeishu,
  draftFeishuReply,
  getFeishuAccount,
  getFeishuConversations,
  getFeishuMessages,
  linkFeishuCustomer,
  sendFeishuMessage,
  type FeishuAnalysis,
  type FeishuConversation,
  type FeishuMessage,
} from '../api/feishu-api'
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
  { value: 'ZH', label: '简体中文（默认）' },
  { value: 'EN', label: '英语 (English)' },
  { value: 'JA', label: '日语 (日本語)' },
  { value: 'ES', label: '西班牙语 (Español)' },
  { value: 'DE', label: '德语 (Deutsch)' },
  { value: 'FR', label: '法语 (Français)' },
  { value: 'RU', label: '俄语 (Русский)' },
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

function isGroupConversation(conv: FeishuConversation) {
  return conv.chatType === 'GROUP'
}

function isMeaningfulLeadSnippet(text?: string | null, messageType?: string | null) {
  if (!text) return false
  if (messageType?.toUpperCase() === 'STICKER') return false
  const cleaned = text.replace(/\[(?:贴纸表情|收到一个表情包|表情包|表情)\]/g, '').trim()
  if (!cleaned || cleaned.startsWith('/')) return false
  return /[\p{L}\p{N}]/u.test(cleaned)
}

function resolveInboundSpeaker(msg: FeishuMessage, conv: FeishuConversation) {
  return msg.senderDisplayName || conv.displayName
}

export function FeishuPage({ embedded = false }: { embedded?: boolean } = {}) {
  const isGuest = useIsGuest()
  const csAccess = useCustomerServiceAccess()
  const actionsDisabled = isGuest || !csAccess.available
  const queryClient = useQueryClient()
  const [filter, setFilter] = useState<string>('ALL')
  const [search, setSearch] = useState('')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [pinnedConversation, setPinnedConversation] = useState<FeishuConversation | null>(null)
  const [notice, setNotice] = useState<{ text: string; isError?: boolean } | null>(null)

  const [targetLanguage, setTargetLanguage] = useState('ZH')
  const [extraInstruction, setExtraInstruction] = useState('')
  const [useKnowledgeBase, setUseKnowledgeBase] = useState(true)
  const [replyText, setReplyText] = useState('')
  const [replyToMessage, setReplyToMessage] = useState<FeishuMessage | null>(null)
  const [draftSources, setDraftSources] = useState<string[]>([])
  const [analysesByConv, setAnalysesByConv] = useState<Record<string, FeishuAnalysis>>({})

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
    channel: 'FEISHU',
    onMessage: (event) => {
      void queryClient.invalidateQueries({ queryKey: ['feishu-conversations'] })
      const currentActiveId = activeIdRef.current
      if (currentActiveId && (!event.conversationId || event.conversationId === currentActiveId)) {
        void queryClient.invalidateQueries({ queryKey: ['feishu-messages', currentActiveId] })
      }
    },
  })

  const accountQuery = useQuery({
    queryKey: ['feishu-account'],
    queryFn: getFeishuAccount,
    enabled: csAccess.available,
  })

  const conversationsQuery = useQuery({
    queryKey: ['feishu-conversations', filter, search],
    queryFn: () => getFeishuConversations(filter, search, 0, 40),
    enabled: csAccess.available,
    refetchInterval: csAccess.available ? (sseConnected ? 60_000 : 15_000) : false,
  })

  const conversations = conversationsQuery.data?.content ?? []
  const activeConversation: FeishuConversation | null =
    conversations.find((item) => item.id === selectedId)
    ?? (pinnedConversation && pinnedConversation.id === selectedId ? pinnedConversation : null)
    ?? conversations[0]
    ?? null
  const activeId = activeConversation?.id ?? null

  useEffect(() => {
    activeIdRef.current = activeId
  }, [activeId])

  const messagesQuery = useQuery({
    queryKey: ['feishu-messages', activeId],
    queryFn: () => getFeishuMessages(activeId!),
    enabled: csAccess.available && Boolean(activeId),
    refetchInterval: csAccess.available ? (sseConnected ? 60_000 : 15_000) : false,
  })

  const customersQuery = useQuery({
    queryKey: ['feishu-link-customers', customerSearch],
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

  const analyzeMutation = useMutation({
    mutationFn: (conversationId: string) => analyzeFeishuConversation(conversationId),
    onSuccess: (result, conversationId) => {
      setAnalysesByConv((prev) => ({ ...prev, [conversationId]: result }))
      setNotice({ text: `AI 意向分析完成（${result.model}）` })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const draftMutation = useMutation({
    mutationFn: ({ conversationId, lang, replyToFeishuMessageId }: { conversationId: string; lang: string; replyToFeishuMessageId?: string | null }) =>
      draftFeishuReply(conversationId, {
        targetLanguage: lang,
        extraInstruction: extraInstruction.trim() || undefined,
        useKnowledgeBase,
        replyToFeishuMessageId: replyToFeishuMessageId ?? undefined,
      }),
    onSuccess: (result) => {
      setReplyText(result.draft)
      setDraftSources(result.knowledgeSources ?? [])
      setNotice({ text: `已起草飞书回复（${result.language}），请核对内容后发送。` })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const sendMutation = useMutation({
    mutationFn: ({ conversationId, text, replyToFeishuMessageId }: { conversationId: string; text: string; replyToFeishuMessageId?: string | null }) =>
      sendFeishuMessage(conversationId, text, replyToFeishuMessageId),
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
      setNotice({ text: '回复已发送至飞书会话。' })
      void queryClient.invalidateQueries({ queryKey: ['feishu-messages', variables.conversationId] })
      void queryClient.invalidateQueries({ queryKey: ['feishu-conversations'] })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const createLeadMutation = useMutation({
    mutationFn: ({ conversationId }: { conversationId: string }) =>
      createLeadFromFeishu(conversationId, {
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
      setNotice({ text: `已一键创建线索并关联客户「${updated.customerName ?? leadCompany}」，历史聊天已回填至客户档案。` })
      void queryClient.invalidateQueries({ queryKey: ['feishu-conversations'] })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  const linkMutation = useMutation({
    mutationFn: ({ conversationId, customerId }: { conversationId: string; customerId: string }) =>
      linkFeishuCustomer(conversationId, customerId),
    onSuccess: (updated) => {
      setSelectedId(updated.id)
      setPinnedConversation(updated)
      setLinkModalOpen(false)
      setNotice({ text: `已关联客户「${updated.customerName ?? ''}」，历史飞书聊天已回填至客户互动记录。` })
      void queryClient.invalidateQueries({ queryKey: ['feishu-conversations'] })
    },
    onError: (err) => setNotice({ text: err.message, isError: true }),
  })

  function openCreateLeadModal(conv: FeishuConversation) {
    setLeadCompany(conv.displayName)
    const latestInbound = messages.filter((m) => m.direction === 'INBOUND').at(-1)
    setLeadContactName(latestInbound?.senderDisplayName || conv.displayName)
    setLeadIndustry('')
    setLeadEmail('')
    setLeadPhone('')
    const latestSubstantive = [...messages]
      .reverse()
      .find((m) => m.direction === 'INBOUND' && isMeaningfulLeadSnippet(m.bodyText, m.messageType))
    const snippet = latestSubstantive?.bodyText
      ?? (isMeaningfulLeadSnippet(conv.lastMessagePreview) ? conv.lastMessagePreview : null)
    setLeadNextAction(snippet ? `跟进飞书询盘：${snippet.slice(0, 80)}` : '跟进飞书客户询盘')
    setLeadModalOpen(true)
  }

  function handleSelectConversation(conv: FeishuConversation) {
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
      replyToFeishuMessageId: replyToMessage?.feishuMessageId ?? null,
    })
  }

  const activeAnalysis = activeId ? analysesByConv[activeId] : undefined
  const messages = messagesQuery.data ?? []
  const messageByFeishuId = new Map<string, FeishuMessage>()
  for (const item of messages) {
    if (item.feishuMessageId) {
      messageByFeishuId.set(item.feishuMessageId, item)
    }
  }
  const activeIsGroup = activeConversation ? isGroupConversation(activeConversation) : false

  return (
    <section className="module-page telegram-page">
      <header className="page-heading module-heading">
        <div>
          <p className="eyebrow">国内 / 外部客户群实时协作</p>
          <h1 style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <ChatsCircle size={24} weight="duotone" color="#0d9488" />
            飞书客服工作台
          </h1>
          <p>免翻墙接入飞书（Feishu / Lark）外部客户群与单聊，支持一键建线索、AI 查知识库起草与精准引用回复。</p>
        </div>

        <div className="tg-header-actions">
          {accountQuery.data?.botName ? (
            <span className="tg-bot-pill" style={{ cursor: 'default' }}>
              机器人：{accountQuery.data.botName}
            </span>
          ) : null}
          <button
            type="button"
            className="button button-secondary"
            disabled={actionsDisabled}
            onClick={() => {
              void queryClient.invalidateQueries({ queryKey: ['feishu-conversations'] })
              if (activeId) void queryClient.invalidateQueries({ queryKey: ['feishu-messages', activeId] })
            }}
          >
            <ArrowClockwise size={15} />刷新消息
          </button>
          <Link className="button button-secondary" to="/app/settings?section=feishu">
            <GearSix size={15} />飞书配置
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
        <aside className="tg-list-pane" aria-label="飞书会话列表">
          <div className="tg-list-top">
            <div className="tg-filter-tabs" role="tablist" aria-label="飞书会话筛选">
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
                aria-label="搜索飞书会话"
                value={search}
                onChange={(event) => setSearch(event.target.value)}
                placeholder="搜群名称、客户名称、消息内容"
              />
            </label>
          </div>

          <div className="tg-conv-list">
            {csAccess.available && conversationsQuery.isPending ? (
              <div className="tg-empty-state"><p>正在加载飞书会话…</p></div>
            ) : conversations.length === 0 ? (
              <div className="tg-empty-state">
                <ChatsCircle size={30} color="#94a3b8" />
                <h3>{csAccess.isLocked ? '当前团队未开通智能客服' : '暂无飞书会话'}</h3>
                <p>
                  {csAccess.isLocked
                    ? '升级企业 SVIP 套餐后，飞书私聊与外部客户群消息将实时推送至此列表。'
                    : accountQuery.data?.configured
                      ? '在飞书里单聊机器人，或把机器人拉进外部客户群发一条消息，会话会自动推送到这里。'
                      : '尚未配置飞书机器人，点击右上角「飞书配置」按 3 步指引免费接入。'}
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
                      {group ? <UsersThree size={18} weight="duotone" /> : (conv.displayName || '飞').slice(0, 1).toUpperCase()}
                    </span>
                    <div className="tg-conv-body">
                      <div className="tg-conv-row">
                        <span className="tg-conv-name">{conv.displayName}</span>
                        <span className="tg-conv-time">{formatShortTime(conv.lastMessageAt)}</span>
                      </div>
                      <span className="tg-conv-preview">{conv.lastMessagePreview || '（无文本预览）'}</span>
                      <div className="tg-conv-tags">
                        {group ? <span className="tg-tag tg-tag-group">外部群</span> : null}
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

        <section className="tg-chat-pane" aria-label="飞书对话详情">
          {!activeConversation ? (
            <div className="tg-empty-state">
              <ChatsCircle size={42} weight="duotone" color="#0d9488" />
              <h3>选择左侧飞书会话开始接待</h3>
              <p>客户在飞书私聊机器人或在外部客户群 @机器人 后，消息会毫秒级推送到这里，支持 AI 查知识库起草并精准引用回复。</p>
            </div>
          ) : (
            <>
              <div className="tg-chat-header">
                <div className="tg-buyer-meta">
                  <span className={`tg-avatar${activeIsGroup ? ' is-group' : ''}`}>
                    {activeIsGroup ? <UsersThree size={18} weight="duotone" /> : (activeConversation.displayName || '飞').slice(0, 1).toUpperCase()}
                  </span>
                  <div>
                    <h2>{activeConversation.displayName}</h2>
                    <div className="tg-buyer-sub">
                      {activeIsGroup ? <span className="tg-tag tg-tag-group">飞书群聊</span> : <span className="tg-tag tg-tag-lang">私聊</span>}
                      <span>chat:{activeConversation.chatId.slice(-8)}</span>
                      {activeConversation.customerName ? (
                        <span className="tg-tag tg-tag-linked">已关联：{activeConversation.customerName}</span>
                      ) : (
                        <span className="tg-tag tg-tag-unmatched">未建档新询盘</span>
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
                          replyToFeishuMessageId: replyToMessage?.feishuMessageId ?? null,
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
                  <div className="tg-empty-state"><p>正在读取飞书消息记录…</p></div>
                ) : messages.length === 0 ? (
                  <div className="tg-empty-state"><p>暂无消息记录</p></div>
                ) : (
                  messages.map((msg) => {
                    const isInbound = msg.direction === 'INBOUND'
                    const isFailed = msg.deliveryStatus === 'FAILED'
                    const speakerName = isInbound
                      ? resolveInboundSpeaker(msg, activeConversation)
                      : (msg.senderMemberName || '我方')
                    const quoted = msg.replyToFeishuMessageId
                      ? messageByFeishuId.get(msg.replyToFeishuMessageId)
                      : undefined
                    return (
                      <div
                        key={msg.id}
                        className={`tg-bubble-row ${isInbound ? 'is-inbound' : 'is-outbound'}${isFailed ? ' is-failed' : ''}`}
                      >
                        {isInbound && activeIsGroup ? (
                          <div className="tg-speaker-label">{speakerName}</div>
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
                          {msg.feishuMessageId && !actionsDisabled ? (
                            <button
                              type="button"
                              className="tg-reply-btn"
                              onClick={() => setReplyToMessage(msg)}
                              title="在飞书中精准引用回复这条消息"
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
                    placeholder="补充报价/交付要点，例如：含 13% 专票，20 套享 95 折，交付周期 15 天"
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
                      replyToFeishuMessageId: replyToMessage?.feishuMessageId ?? null,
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
                    aria-label="飞书回复内容"
                    value={replyText}
                    disabled={actionsDisabled || sendMutation.isPending}
                    onChange={(event) => setReplyText(event.target.value)}
                    onKeyDown={(event) => {
                      if ((event.ctrlKey || event.metaKey) && event.key === 'Enter' && replyText.trim() && !actionsDisabled) {
                        event.preventDefault()
                        sendMutation.mutate({
                          conversationId: activeConversation.id,
                          text: replyText.trim(),
                          replyToFeishuMessageId: replyToMessage?.feishuMessageId ?? null,
                        })
                      }
                    }}
                    placeholder={isGuest
                      ? '游客模式下仅供预览演示，登录后可直接回复飞书客户'
                      : !csAccess.available
                        ? '当前团队暂未开通智能客服权限，升级企业 SVIP 后即可回复飞书客户'
                        : '输入回复内容，或先点上方「AI 起草回复」核对后发送（Ctrl+Enter 快捷发送）'}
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
        <div className="tg-modal-backdrop" role="dialog" aria-modal="true" aria-label="一键从飞书询盘建线索">
          <form
            className="tg-modal"
            onSubmit={(event) => {
              event.preventDefault()
              if (!leadCompany.trim() || !leadContactName.trim()) return
              createLeadMutation.mutate({ conversationId: activeConversation.id })
            }}
          >
            <div className="tg-modal-head">
              <h3>一键建线索并关联飞书会话</h3>
              <button type="button" className="icon-button" onClick={() => setLeadModalOpen(false)} aria-label="关闭弹窗">
                <X size={18} />
              </button>
            </div>
            <div className="tg-modal-grid">
              <label className="is-full">
                <span>公司 / 客户名称 *</span>
                <input
                  aria-label="公司或客户名称"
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
                  placeholder="例如：新能源 / 智能制造 / SaaS"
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
