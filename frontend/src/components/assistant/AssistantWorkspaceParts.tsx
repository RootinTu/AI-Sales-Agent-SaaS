import {
  Check,
  CircleNotch,
  EnvelopeSimple,
  GearSix,
  Paperclip,
  PaperPlaneTilt,
  Robot,
  ShieldCheck,
  Sparkle,
  UserCircle,
  WarningCircle,
  Wrench,
  X,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type CSSProperties, type ReactNode, useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { type AiModelStatus } from '../../api/ai-settings-api'
import { type UploadedFile } from '../../api/files-api'
import { approveApproval, getApproval, rejectApproval, type Approval } from '../../api/approvals-api'
import {
  approveAgentWriteAction,
  getAgentWriteAction,
  rejectAgentWriteAction,
  type AgentPendingWriteAction,
} from '../../api/mcp-chat-api'
import { getMembers, getTeamTokenBudget, updateMemberTokenQuota, updateTeamTokenBudget, type AdminMember, type TeamTokenBudget } from '../../api/admin-api'
import { ApiError } from '../../api/axios-client'
import { useIsGuest } from '../../auth/use-auth'
import { MarkdownContent } from '../MarkdownContent'
import { syncLocalAgentWriteAction } from './agent-local-storage'
import { AssistantActivity } from './AssistantActivity'
import {
  AGENT_PLAN_SMALL_DEFAULTS,
  formatAfpCoeff,
  formatAfpValue,
  getAgentModelMeta,
} from './agent-model-catalog'
import {
  formatCompactNumber,
  formatFileSize,
  formatTime,
  shouldShowStreamError,
  type AssistantChatSession,
  type AssistantToolGuide,
  type ChatMessage,
} from './assistant-session'

/**
 * 通用的助手消息区与底部输入栏，内置滚动容器和输入框引用管理。
 * 由业务侧「MCP 助手」和顶栏切入的「自主 Agent 空间」共同复用。
 */
export function AssistantConversationPane({
  session,
  guides,
  guidesAriaLabel,
  emptyTitle,
  emptyIntro,
  loadingHistoryTitle,
  attachmentAriaLabel,
  placeholder,
  modelSelector,
  extraFooterMeta,
}: {
  session: AssistantChatSession
  guides: AssistantToolGuide[]
  guidesAriaLabel: string
  emptyTitle: string
  emptyIntro: string
  loadingHistoryTitle: string
  attachmentAriaLabel: string
  placeholder: string
  modelSelector?: ReactNode
  extraFooterMeta?: ReactNode
}) {
  const messageListRef = useRef<HTMLDivElement | null>(null)
  const composerRef = useRef<HTMLTextAreaElement | null>(null)
  const fileInputRef = useRef<HTMLInputElement | null>(null)

  useEffect(() => {
    const messageList = messageListRef.current
    if (!messageList || typeof messageList.scrollTo !== 'function') return
    messageList.scrollTo({
      top: messageList.scrollHeight,
      behavior: 'smooth',
    })
  }, [session.chatMessages, session.isPending])

  useEffect(() => {
    if (session.focusSignal === 0) return
    const timer = window.setTimeout(() => {
      const textarea = composerRef.current
      if (!textarea) return
      textarea.focus()
      textarea.setSelectionRange(textarea.value.length, textarea.value.length)
    }, 0)
    return () => window.clearTimeout(timer)
  }, [session.focusSignal])

  return (
    <>
      <div ref={messageListRef} className="mcp-message-list" aria-live="polite">
        {session.messagesQuery.isFetching && session.activeConversationId ? (
          <article className="mcp-message is-assistant">
            <span className="mcp-avatar" aria-hidden><Robot size={20} /></span>
            <div className="mcp-bubble">
              <ThinkingSkeleton title={loadingHistoryTitle} />
            </div>
          </article>
        ) : null}
        {session.chatMessages.length === 0 && !session.messagesQuery.isFetching ? (
          <div className="mcp-empty-chat">
            <h2>{emptyTitle}</h2>
            <p className="mcp-empty-intro">{emptyIntro}</p>
          </div>
        ) : null}
        {session.chatMessages.map((message) => (
          <article key={message.id} className={`mcp-message is-${message.role}`}>
            <span className="mcp-avatar" aria-hidden>
              {message.role === 'user' ? <UserCircle size={20} /> : <Robot size={20} />}
            </span>
            <div className="mcp-bubble">
              {message.role === 'assistant' ? (
                <AssistantOutput message={message} />
              ) : (
                <>
                  <p>{message.content}</p>
                  <MessageAttachmentList attachments={message.attachments ?? []} />
                </>
              )}
            </div>
          </article>
        ))}
      </div>

      <form
        className="mcp-composer"
        onSubmit={(event) => {
          event.preventDefault()
          void session.submit()
        }}
      >
        <div className="mcp-tool-capsules" aria-label={guidesAriaLabel}>
          {guides.map((guide) => (
            <button
              key={guide.tool}
              type="button"
              disabled={session.disabled || session.isPending}
              aria-label={`套用${guide.label}模板`}
              title={guide.result}
              onClick={() => session.applyToolTemplate(guide.say)}
            >
              <Wrench size={13} />
              <span>{guide.label}</span>
            </button>
          ))}
        </div>
        {session.attachments.length ? (
          <div className="mcp-attachment-list" aria-label="已选择附件">
            {session.attachments.map((file) => (
              <span key={file.id} title={file.filename}>
                <Paperclip size={13} />
                <b>{file.filename}</b>
                <small>{formatFileSize(file.sizeBytes)}</small>
                <button
                  type="button"
                  aria-label={`移除附件 ${file.filename}`}
                  disabled={session.isPending || session.uploadingAttachments}
                  onClick={() => session.removeAttachment(file.id)}
                >
                  <X size={12} />
                </button>
              </span>
            ))}
          </div>
        ) : null}
        {session.attachmentError ? <p className="mcp-attachment-error" role="alert">{session.attachmentError}</p> : null}
        <textarea
          ref={composerRef}
          value={session.input}
          disabled={session.disabled || session.uploadingAttachments}
          onChange={(event) => session.setInput(event.target.value)}
          onKeyDown={(event) => {
            if (event.key !== 'Enter' || event.shiftKey || event.nativeEvent.isComposing) return
            event.preventDefault()
            void session.submit()
          }}
          placeholder={placeholder}
          rows={2}
        />
        <div className="mcp-composer-footer">
          <div className="mcp-composer-tools">
            <input
              ref={fileInputRef}
              className="mcp-file-input"
              type="file"
              multiple
              disabled={session.disabled}
              aria-label={attachmentAriaLabel}
              onChange={session.handleAttachmentChange}
            />
            <button
              type="button"
              aria-label="选择附件"
              title="选择报价、方案、合同等附件，发送消息时才会上传"
              disabled={session.disabled || session.isPending || session.uploadingAttachments || session.attachments.length >= 5}
              onClick={() => fileInputRef.current?.click()}
            >
              <Paperclip size={18} />
            </button>
            {modelSelector ?? <span><Sparkle size={15} />{session.modelQuery.data?.model ?? 'qwen3.5-plus'}</span>}
            {extraFooterMeta}
            {session.uploadingAttachments ? <span><CircleNotch size={15} className="mcp-spin" />正在上传附件</span> : null}
          </div>
          <button
            className="mcp-send-button"
            type="submit"
            aria-label="发送指令"
            disabled={session.disabled || session.isPending || session.uploadingAttachments || !session.input.trim()}
          >
            <PaperPlaneTilt size={21} weight="fill" />
          </button>
        </div>
      </form>
    </>
  )
}

const AGENT_PROVIDER_LABELS: Record<string, string> = {
  QWEN: '通义千问（百炼）',
  VOLCENGINE_ARK: '火山方舟 Agent Plan',
  OPENAI_COMPATIBLE: 'OpenAI 兼容通道',
}

/**
 * 自主 Agent 空间专属的独立用量面板（与 MCP 助手的免费额度配额面板完全解耦）。
 */
export function AgentUsagePanel({
  status,
  loading,
  activeModel,
  usesIndependentChannel,
}: {
  status?: AiModelStatus
  loading: boolean
  activeModel: string
  usesIndependentChannel: boolean
}) {
  const agentConfig = status?.agent
  const agentUsage = status?.usage?.agent
  const agentTotalTokens = agentUsage?.totalTokens ?? 0
  const agentCalls = agentUsage?.successfulCalls ?? 0
  const topModels = (agentUsage?.models ?? []).slice(0, 3)
  const providerCode = usesIndependentChannel
    ? (agentConfig?.provider ?? 'VOLCENGINE_ARK')
    : (status?.provider ?? 'QWEN')
  const providerLabel = AGENT_PROVIDER_LABELS[providerCode] ?? providerCode
  const channelBadgeText = usesIndependentChannel
    ? '独立通道已就绪'
    : agentConfig?.enabled
      ? '当前切回默认通道'
      : '沿用默认模型'
  const activeMeta = getAgentModelMeta(activeModel || status?.model || '')
  const showAfpMeters = usesIndependentChannel && providerCode === 'VOLCENGINE_ARK'
  const fiveHourAfp = agentUsage?.last5HoursAfp ?? 0
  const weeklyAfp = agentUsage?.last7DaysAfp ?? 0
  const monthlyAfp = agentUsage?.last30DaysAfp ?? 0
  const fiveHourLimit = agentUsage?.fiveHourAfpLimit ?? AGENT_PLAN_SMALL_DEFAULTS.fiveHourAfp
  const weeklyLimit = agentUsage?.weeklyAfpLimit ?? AGENT_PLAN_SMALL_DEFAULTS.weeklyAfp
  const monthlyLimit = agentUsage?.monthlyAfpLimit ?? AGENT_PLAN_SMALL_DEFAULTS.monthlyAfp

  return (
    <section className="mcp-model-panel agent-usage-panel" aria-label="自主 Agent 用量统计">
      <header>
        <strong>Agent 通道用量</strong>
        <span className={`agent-channel-pill${usesIndependentChannel ? ' is-independent' : ''}`}>{channelBadgeText}</span>
      </header>
      {loading ? (
        <div className="mcp-model-loading"><span /><span /><span /></div>
      ) : (
        <>
          <div className="agent-usage-active-model">
            <small>
              {providerLabel}
              {activeMeta.afpCoeff != null ? ` · ${activeMeta.tierLabel} · ${formatAfpCoeff(activeMeta.afpCoeff)} AFP` : ''}
            </small>
            <strong><Sparkle size={13} />{activeModel || status?.model || '-'}</strong>
          </div>
          {showAfpMeters ? (
            <div className="agent-afp-windows" aria-label="Agent 燃料值 AFP 估算">
              <AfpWindowRow label="近 5 小时" used={fiveHourAfp} limit={fiveHourLimit} />
              <AfpWindowRow label="本周（周一刷新）" used={weeklyAfp} limit={weeklyLimit} />
              <AfpWindowRow label="近一月" used={monthlyAfp} limit={monthlyLimit} />
            </div>
          ) : null}
          <div className="mcp-usage-breakdown">
            <span>
              <small>Agent 累计 Token</small>
              <strong>{formatCompactNumber(agentTotalTokens)}</strong>
            </span>
            <span>
              <small>自主调用</small>
              <strong>{formatCompactNumber(agentCalls)}</strong>
            </span>
          </div>
          {agentTotalTokens > 0 ? (
            <p className="agent-usage-io-note">
              输入 {formatCompactNumber(agentUsage?.inputTokens ?? 0)} · 输出 {formatCompactNumber(agentUsage?.outputTokens ?? 0)}
              {showAfpMeters ? ` · 累计约 ${formatAfpValue(agentUsage?.totalEstimatedAfp ?? 0)} AFP` : ''}
            </p>
          ) : null}
          {topModels.length > 0 ? (
            <div className="agent-usage-models" aria-label="Agent 按模型用量">
              {topModels.map((item) => (
                <div key={`${item.provider}:${item.model}`}>
                  <code>{item.model}</code>
                  <span>
                    {formatCompactNumber(item.totalTokens)}
                    {item.estimatedAfp != null && item.provider === 'VOLCENGINE_ARK' ? ` · ${formatAfpValue(item.estimatedAfp)} AFP` : ''}
                  </span>
                </div>
              ))}
            </div>
          ) : (
            <p className="agent-usage-io-note">
              {usesIndependentChannel ? '独立套餐按 AFP 燃料值抵扣，不占用 MCP 免费对话配额。' : '可在设置中开启火山方舟 Agent Plan 独立通道。'}
            </p>
          )}
          <Link to="/app/settings#model" className="mcp-quota-button agent-settings-link">
            <GearSix size={13} />
            <span>管理 Agent 模型通道</span>
          </Link>
          {agentUsage?.lastCalledAt ? <p className="mcp-model-time">最近调用：{formatTime(agentUsage.lastCalledAt)}</p> : null}
        </>
      )}
    </section>
  )
}

function AfpWindowRow({ label, used, limit }: { label: string; used: number; limit: number }) {
  const ratio = limit > 0 ? Math.min(100, Math.round((used / limit) * 1000) / 10) : 0
  return (
    <div className="agent-afp-row">
      <div className="agent-afp-row-head">
        <span>{label}</span>
        <strong>{formatAfpValue(used)} / {formatCompactNumber(limit)} AFP</strong>
      </div>
      <div className="agent-afp-bar" aria-hidden>
        <span style={{ width: `${Math.min(100, ratio)}%` }} />
      </div>
    </div>
  )
}

export function ModelInfoPanel({ status, loading, canAllocate, onAllocate }: {
  status?: AiModelStatus
  loading: boolean
  canAllocate: boolean
  onAllocate: () => void
}) {
  const usage = status?.usage
  const totalTokens = usage?.totalTokens ?? 0
  const memberUsedTokens = usage?.memberUsedTokens ?? 0
  const memberAllocatedTokens = usage?.memberAllocatedTokens ?? null
  const embeddingAllocated = usage?.memberEmbeddingAllocatedTokens ?? null
  const embeddingUsed = usage?.memberEmbeddingUsedTokens ?? 0
  const embeddingModelName = status?.embeddingModel ?? 'qwen3.7-text-embedding-flash'
  const usesPersonalKey = Boolean(status?.configScope === 'PERSONAL' && status?.ready)
  return (
    <section className="mcp-model-panel" aria-label="用量统计">
      <header>
        <strong>MCP 额度统计</strong>
        <span>
          {usesPersonalKey
            ? '个人密钥 · 不限团队额度'
            : memberAllocatedTokens == null
              ? '未分配额度'
              : `剩 ${formatCompactNumber(usage?.memberRemainingTokens ?? 0)}`}
        </span>
      </header>
      {loading ? (
        <div className="mcp-model-loading"><span /><span /><span /></div>
      ) : (
        <>
          {usesPersonalKey ? (
            <div className="mcp-embedding-unbounded">
              <span>当前使用个人专属 API Key</span>
              <small>直接消耗你的个人模型账号额度，不占用团队分配额度</small>
            </div>
          ) : memberAllocatedTokens == null || memberAllocatedTokens <= 0 ? (
            <div className="mcp-usage-total is-blocked"><span>普通模型不可用</span><strong>0</strong><small>可用 Token</small></div>
          ) : (
            <TokenProgress label="剩余额度" value={memberUsedTokens} total={memberAllocatedTokens} tone="blue" />
          )}

          <div className="mcp-embedding-quota-block" aria-label="向量模型配额">
            {embeddingAllocated != null && embeddingAllocated > 0 ? (
              <TokenProgress
                label={`向量模型 · ${embeddingModelName}`}
                value={embeddingUsed}
                total={embeddingAllocated}
                tone="green"
              />
            ) : (
              <div className="mcp-embedding-unbounded">
                <span>向量模型 · {embeddingModelName}</span>
                <small>
                  {embeddingAllocated === 0
                    ? '已停用（0 额度）'
                    : `已用 ${formatCompactNumber(embeddingUsed)} · 未单独设限`}
                </small>
              </div>
            )}
          </div>

          <div className="mcp-usage-breakdown">
            <span><small>团队累计</small><strong>{formatCompactNumber(totalTokens)}</strong></span>
            <span><small>模型调用</small><strong>{formatCompactNumber(usage?.successfulCalls ?? 0)}</strong></span>
          </div>
          <div className="mcp-model-meta">
            <span>{status?.model ?? '-'}</span>
            <span>{modelStatusLabel(status?.status)}</span>
          </div>
          {canAllocate ? <button type="button" className="mcp-quota-button" onClick={onAllocate}>Token 分配</button> : null}
          {usage?.lastCalledAt ? <p className="mcp-model-time">最近调用：{formatTime(usage.lastCalledAt)}</p> : null}
        </>
      )}
    </section>
  )
}

type TokenAllocationTrack = 'chat' | 'embedding'

export function TokenAllocationDialog({ onClose }: { onClose: () => void }) {
  const queryClient = useQueryClient()
  const [track, setTrack] = useState<TokenAllocationTrack>('chat')
  const [totalInput, setTotalInput] = useState<string | null>(null)
  const [embeddingTotalInput, setEmbeddingTotalInput] = useState<string | null>(null)
  const [page, setPage] = useState(0)
  const budgetQuery = useQuery({ queryKey: ['team-token-budget'], queryFn: getTeamTokenBudget })
  const query = useQuery({
    queryKey: ['admin-members', 'token-allocation', page],
    queryFn: () => getMembers({ keyword: '', role: '', status: 'ACTIVE', page, size: 20 }),
  })
  const isEmbedding = track === 'embedding'
  const totalValue = totalInput ?? (budgetQuery.data?.totalTokens == null ? '' : String(budgetQuery.data.totalTokens))
  const totalInvalid = !/^\d+$/.test(totalValue) || Number(totalValue) > 1_000_000_000_000
    || !Number.isSafeInteger(Number(totalValue)) || Number(totalValue) < (budgetQuery.data?.allocatedTokens ?? 0)

  const embeddingAllocated = budgetQuery.data?.embeddingAllocatedTokens ?? 0
  const embeddingTotalValue = embeddingTotalInput ?? (
    budgetQuery.data?.embeddingTotalTokens == null ? '' : String(budgetQuery.data.embeddingTotalTokens)
  )
  const embeddingTotalInvalid = embeddingTotalValue.trim() !== '' && (
    !/^\d+$/.test(embeddingTotalValue.trim()) || Number(embeddingTotalValue) > 1_000_000_000_000
    || !Number.isSafeInteger(Number(embeddingTotalValue)) || Number(embeddingTotalValue) < embeddingAllocated
  )

  const budgetUnavailable = budgetQuery.isError && budgetQuery.error instanceof ApiError && budgetQuery.error.status === 404
  const budgetMutation = useMutation({
    mutationFn: () => {
      if (isEmbedding) {
        return updateTeamTokenBudget({
          totalTokens: budgetQuery.data?.totalTokens ?? 0,
          embeddingTotalTokens: embeddingTotalValue.trim() === '' ? null : Number(embeddingTotalValue),
          updateEmbeddingBudget: true,
        })
      }
      return updateTeamTokenBudget(Number(totalValue))
    },
    onSuccess: async (budget) => {
      queryClient.setQueryData(['team-token-budget'], budget)
      setTotalInput(null)
      setEmbeddingTotalInput(null)
      await queryClient.invalidateQueries({ queryKey: ['ai-model-status'] })
    },
  })
  return (
    <div className="admin-modal-backdrop" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget) onClose() }}>
      <section className="admin-modal mcp-token-modal" role="dialog" aria-modal="true" aria-labelledby="token-allocation-title">
        <header>
          <span className="drawer-title-icon"><Sparkle size={20} /></span>
          <div>
            <h2 id="token-allocation-title">Token 分配</h2>
            <p>支持为 MCP 普通对话模型与知识库向量模型分别设定团队总额与个人配额。</p>
          </div>
          <button className="icon-button" type="button" onClick={onClose} aria-label="关闭"><X size={18} /></button>
        </header>
        <div className="mcp-token-mode-tabs" role="tablist" aria-label="配额模型类别">
          <button
            type="button"
            role="tab"
            aria-selected={!isEmbedding}
            className={!isEmbedding ? 'is-active' : ''}
            onClick={() => setTrack('chat')}
          >
            普通模型配额
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={isEmbedding}
            className={isEmbedding ? 'is-active' : ''}
            onClick={() => setTrack('embedding')}
          >
            向量模型配额
          </button>
        </div>
        <div className="mcp-token-budget">
          {!isEmbedding ? (
            <>
              <form onSubmit={(event) => { event.preventDefault(); if (!totalInvalid && budgetQuery.isSuccess) budgetMutation.mutate() }}>
                <label htmlFor="team-token-total">团队 Token 总额</label>
                <input id="team-token-total" inputMode="numeric" value={totalValue} onChange={(event) => setTotalInput(event.target.value)} placeholder="先设置总额" />
                <button className="button button-primary" type="submit" disabled={totalInvalid || budgetMutation.isPending || !budgetQuery.isSuccess}>保存总额</button>
              </form>
              {budgetQuery.data ? <div className="mcp-token-budget-stats" aria-label="团队 Token 预算">
                <span>总额 <strong>{budgetQuery.data.totalTokens == null ? '未设置' : formatCompactNumber(budgetQuery.data.totalTokens)}</strong></span>
                <span>已分配 <strong>{formatCompactNumber(budgetQuery.data.allocatedTokens)}</strong></span>
                <span>待分配 <strong>{budgetQuery.data.unallocatedTokens == null ? '—' : formatCompactNumber(budgetQuery.data.unallocatedTokens)}</strong></span>
              </div> : null}
            </>
          ) : (
            <>
              <form onSubmit={(event) => { event.preventDefault(); if (!embeddingTotalInvalid && budgetQuery.isSuccess && budgetQuery.data?.totalTokens != null) budgetMutation.mutate() }}>
                <label htmlFor="team-embedding-token-total">团队向量模型 Token 总额</label>
                <input
                  id="team-embedding-token-total"
                  inputMode="numeric"
                  value={embeddingTotalValue}
                  onChange={(event) => setEmbeddingTotalInput(event.target.value)}
                  placeholder="留空不单独限额，例如 1000000"
                />
                <button
                  className="button button-primary"
                  type="submit"
                  disabled={budgetQuery.data?.totalTokens == null || embeddingTotalInvalid || budgetMutation.isPending || !budgetQuery.isSuccess}
                >
                  保存向量总额
                </button>
              </form>
              {budgetQuery.data ? <div className="mcp-token-budget-stats" aria-label="团队向量模型 Token 预算">
                <span>向量总额 <strong>{budgetQuery.data.embeddingTotalTokens == null ? '未单独设限' : formatCompactNumber(budgetQuery.data.embeddingTotalTokens)}</strong></span>
                <span>已分配 <strong>{formatCompactNumber(embeddingAllocated)}</strong></span>
                <span>待分配 <strong>{budgetQuery.data.embeddingUnallocatedTokens == null ? '—' : formatCompactNumber(budgetQuery.data.embeddingUnallocatedTokens)}</strong></span>
              </div> : null}
            </>
          )}
          {budgetQuery.isError ? <p role="alert">{budgetUnavailable ? '当前后端版本尚未提供 Token 总额接口，请先部署包含此功能的后端和数据库迁移。' : budgetQuery.error.message}</p> : null}
          {budgetMutation.isError ? <p role="alert">{budgetMutation.error.message}</p> : null}
        </div>
        <div className="mcp-token-member-list">
          {query.data?.content.map((member) => (
            <TokenAllocationRow
              key={`${member.id}:${track}`}
              member={member}
              budget={budgetQuery.data}
              track={track}
            />
          ))}
          {query.isPending ? <p className="audit-state">正在读取成员用量…</p> : null}
          {query.isError ? <p className="audit-state is-error">{query.error.message}</p> : null}
        </div>
        <footer>
          <span className="mcp-token-pagination">{query.data ? `${query.data.totalElements} 位成员 · 第 ${page + 1} 页` : ''}</span>
          <button className="button button-secondary" type="button" disabled={page === 0} onClick={() => setPage((value) => value - 1)}>上一页</button>
          <button className="button button-secondary" type="button" disabled={!query.data || query.data.last} onClick={() => setPage((value) => value + 1)}>下一页</button>
          <button className="button button-secondary" type="button" onClick={onClose}>完成</button>
        </footer>
      </section>
    </div>
  )
}

function TokenAllocationRow({
  member,
  budget,
  track,
}: {
  member: AdminMember
  budget?: TeamTokenBudget
  track: TokenAllocationTrack
}) {
  const queryClient = useQueryClient()
  const isEmbedding = track === 'embedding'
  const currentAllocated = isEmbedding ? (member.embeddingAllocatedTokens ?? null) : member.allocatedTokens
  const currentUsed = isEmbedding ? (member.embeddingUsedTokens ?? 0) : member.usedTokens
  const [value, setValue] = useState(currentAllocated == null ? '' : String(currentAllocated))
  const mutation = useMutation({
    mutationFn: () => {
      const parsed = value.trim() === '' ? null : Number(value)
      if (isEmbedding) {
        return updateMemberTokenQuota(member.id, {
          embeddingAllocatedTokens: parsed,
          updateAllocatedQuota: false,
          updateEmbeddingQuota: true,
        })
      }
      return updateMemberTokenQuota(member.id, parsed)
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['admin-members'] })
      await queryClient.invalidateQueries({ queryKey: ['team-token-budget'] })
      await queryClient.invalidateQueries({ queryKey: ['ai-model-status'] })
    },
  })
  const hasTeamBudget = isEmbedding ? budget?.embeddingTotalTokens != null : budget?.totalTokens != null
  const maxForMember = isEmbedding
    ? (budget?.embeddingUnallocatedTokens ?? 0) + (member.embeddingAllocatedTokens ?? 0)
    : (budget?.unallocatedTokens ?? 0) + (member.allocatedTokens ?? 0)
  const invalid = value.trim() !== '' && (!/^\d+$/.test(value.trim()) || !Number.isSafeInteger(Number(value))
    || Number(value) > 1_000_000_000_000 || Number(value) > maxForMember)
  return (
    <div className="mcp-token-member-row">
      <span className="member-identity">
        <i>{member.displayName.slice(0, 1)}</i>
        <span>
          <strong>{member.displayName}</strong>
          <small>已用 {formatCompactNumber(currentUsed)} {isEmbedding ? '向量' : ''} Token</small>
        </span>
      </span>
      <label>
        <span>{isEmbedding ? '向量额度' : '分配额度'} · 最多 {formatCompactNumber(maxForMember)}</span>
        <input
          aria-label={isEmbedding ? `${member.displayName} 向量模型 Token 额度` : `${member.displayName} Token 额度`}
          inputMode="numeric"
          placeholder="未分配"
          value={value}
          onChange={(event) => setValue(event.target.value)}
        />
      </label>
      <button
        className="button button-primary"
        type="button"
        disabled={!hasTeamBudget || invalid || mutation.isPending}
        onClick={() => mutation.mutate()}
      >
        {mutation.isPending ? '保存中' : '保存'}
      </button>
      {mutation.isError ? <p role="alert">{mutation.error.message}</p> : null}
      {mutation.isSuccess ? <p className="is-success">已更新</p> : null}
    </div>
  )
}

function TokenProgress({ label, value, total, tone = 'blue' }: { label: string; value: number; total: number; tone?: 'blue' | 'green' | 'amber' }) {
  const percent = percentage(Math.max(0, total - value), total)
  return (
    <div className={`mcp-token-progress is-${tone}`}>
      <div><span>{label}</span><strong>{percent}%</strong></div>
      <progress value={percent} max={100} aria-label={`${label} ${percent}%`} />
      <span style={{ '--progress': `${percent}%` } as CSSProperties} aria-hidden />
      <small>已用 {formatCompactNumber(value)} / {formatCompactNumber(total)}</small>
    </div>
  )
}

function MessageAttachmentList({ attachments }: { attachments: UploadedFile[] }) {
  if (!attachments.length) return null
  return (
    <div className="mcp-message-attachments" aria-label="消息附件">
      {attachments.map((file) => (
        <span key={file.id} title={file.filename}>
          <Paperclip size={13} />
          <b>{file.filename}</b>
          <small>{formatFileSize(file.sizeBytes)}</small>
        </span>
      ))}
    </div>
  )
}

function AssistantOutput({ message }: { message: ChatMessage }) {
  const traces = message.traces ?? []
  const approvalIds = dataApprovalIds(message.data)
  const pendingWriteActions = dataPendingWriteActions(message.data)
  const isAgentMode = message.data?.assistantMode === 'AGENT'
  const progressSteps = (message.progressSteps && message.progressSteps.length > 0)
    ? message.progressSteps
    : (message.progress ? [message.progress] : [])
  const thinkingTitle = message.thinkingLabel ?? (isAgentMode ? '自主 Agent 思考中' : '助手正在处理')
  const knowledgeSources = Array.isArray(message.data?.knowledgeSources)
    ? message.data.knowledgeSources.flatMap((source: unknown) => {
      if (!source || typeof source !== 'object') return []
      const item = source as Record<string, unknown>
      return typeof item.documentId === 'string' && typeof item.title === 'string'
        ? [{ documentId: item.documentId, title: item.title, pageNumber: typeof item.pageNumber === 'number' ? item.pageNumber : null }]
        : []
    }) : []
  const hasInlineCitations = knowledgeSources.length > 0 && /\[资料\s*\d+/.test(message.content)
  const uniqueFallbackSources = hasInlineCitations
    ? []
    : knowledgeSources.filter((source, index, list) => list.findIndex((item) => item.documentId === source.documentId) === index)
  return (
    <div className="mcp-assistant-output">
      {message.streaming ? (
        <div className={`mcp-thinking-chain${isAgentMode ? ' is-agent' : ''}`} aria-label={isAgentMode ? '自主 Agent 思考链' : '助手执行进度'}>
          <div className="mcp-pending-head">
            <CircleNotch size={16} className="mcp-spin" />
            <strong>{thinkingTitle}</strong>
            {isAgentMode ? <em className="mcp-output-mode-badge">自主 Agent</em> : null}
          </div>
          {progressSteps.length > 0 ? (
            <ol className="mcp-thinking-chain-list">
              {progressSteps.map((step, index) => {
                const isLatest = index === progressSteps.length - 1
                return (
                  <li key={`${index}-${step}`} className={isLatest ? 'is-active' : 'is-done'}>
                    <span className="mcp-chain-dot" aria-hidden />
                    <span>{step}</span>
                  </li>
                )
              })}
            </ol>
          ) : null}
        </div>
      ) : null}
      {message.content || !message.streaming ? (
        <section className="mcp-output-card">
          <header>
            <Sparkle size={14} />结果输出
            {isAgentMode ? <em className="mcp-output-mode-badge">自主 Agent</em> : null}
          </header>
          <div className="mcp-output-body">
            {message.content ? <MarkdownContent content={message.content} citations={knowledgeSources} /> : null}
            {message.streaming && message.content ? <span className="mcp-stream-cursor" aria-hidden>▍</span> : null}
          </div>
        </section>
      ) : null}
      {uniqueFallbackSources.length > 0 && (
        <div className="mcp-knowledge-sources" aria-label="知识库引用">
          {uniqueFallbackSources.map((source, index) => (
            <Link key={`${source.documentId}-${index}`} to={`/app/knowledge?document=${encodeURIComponent(source.documentId)}`}>
              {source.title}{source.pageNumber ? ` · 第 ${source.pageNumber} 页` : ''}
            </Link>
          ))}
        </div>
      )}
      {shouldShowStreamError(message) ? <p role="alert" className="mcp-stream-error"><WarningCircle size={15} />{message.error}</p> : null}

      <AssistantActivity summary={message.reasoningSummary} traces={traces} data={message.data} />

      {approvalIds.map((approvalId) => (
        <InlineApproval key={approvalId} approvalId={approvalId} />
      ))}

      {pendingWriteActions.map((action) => (
        <InlineWriteAction key={action.id} initialAction={action} />
      ))}
    </div>
  )
}

const autoPromptedWriteActionIds = new Set<string>()

function isFreshWriteAction(action: AgentPendingWriteAction) {
  const createdMs = action.createdAt ? Date.parse(action.createdAt) : Number.NaN
  return Number.isNaN(createdMs) || Date.now() - createdMs < 5 * 60 * 1000
}

function InlineWriteAction({ initialAction }: { initialAction: AgentPendingWriteAction }) {
  const isGuest = useIsGuest()
  const queryClient = useQueryClient()
  const needsLiveVerification =
    !isGuest &&
    typeof getAgentWriteAction === 'function' &&
    initialAction.status === 'PENDING'
  const query = useQuery({
    queryKey: ['agent-write-action', initialAction.id],
    queryFn: async () => (await getAgentWriteAction(initialAction.id)) ?? initialAction,
    placeholderData: initialAction,
    staleTime: 0,
    refetchOnMount: 'always',
    retry: false,
    enabled: needsLiveVerification,
  })
  const cachedOrLive = query.isPlaceholderData ? undefined : query.data
  // 终态优先：服务端已回填的终态（APPROVED/REJECTED/FAILED）绝不被 React Query 旧 PENDING 缓存覆盖。
  const action =
    cachedOrLive && cachedOrLive.status !== 'PENDING'
      ? cachedOrLive
      : initialAction.status !== 'PENDING'
        ? initialAction
        : (cachedOrLive ?? initialAction)
  const pending = action.status === 'PENDING'
  const verifyingStatus = needsLiveVerification && pending && query.isFetching
  const verificationFailed = needsLiveVerification && pending && !query.isFetching && query.isError
  const verificationError = verificationFailed
    ? (query.error instanceof Error && query.error.message.trim()
      ? query.error.message
      : '写入操作状态核验失败，请重新核验后再操作。')
    : null
  const [canAutoOpen] = useState(() => !isGuest && !autoPromptedWriteActionIds.has(initialAction.id))
  const [modalOverride, setModalOverride] = useState<'open' | 'closed' | null>(null)
  const autoOpenActive =
    modalOverride === null &&
    canAutoOpen &&
    !verifyingStatus &&
    !verificationFailed &&
    pending &&
    isFreshWriteAction(action)
  const modalOpen = pending && !verificationFailed && (modalOverride === 'open' || autoOpenActive)

  useEffect(() => {
    if (initialAction.status !== 'PENDING') {
      queryClient.setQueryData<AgentPendingWriteAction>(
        ['agent-write-action', initialAction.id],
        (prev) => (prev && prev.status !== 'PENDING' ? prev : initialAction),
      )
    }
  }, [initialAction, queryClient])

  useEffect(() => {
    if (autoOpenActive) {
      autoPromptedWriteActionIds.add(action.id)
    }
  }, [autoOpenActive, action.id])

  useEffect(() => {
    if (
      query.data &&
      !query.isPlaceholderData &&
      (query.data.status !== initialAction.status ||
        (query.data.resultSummary ?? null) !== (initialAction.resultSummary ?? null))
    ) {
      syncLocalAgentWriteAction(query.data)
    }
  }, [query.data, query.isPlaceholderData, initialAction.status, initialAction.resultSummary])

  const approveMutation = useMutation({
    mutationFn: () => approveAgentWriteAction(action.id),
    onSuccess: (updated) => finishDecision(updated),
    onError: () => {
      void queryClient.invalidateQueries({ queryKey: ['agent-write-action', action.id] })
    },
  })
  const rejectMutation = useMutation({
    mutationFn: () => rejectAgentWriteAction(action.id),
    onSuccess: (updated) => finishDecision(updated),
    onError: () => {
      void queryClient.invalidateQueries({ queryKey: ['agent-write-action', action.id] })
    },
  })

  function finishDecision(updated: AgentPendingWriteAction) {
    queryClient.setQueryData(['agent-write-action', action.id], updated)
    syncLocalAgentWriteAction(updated)
    setModalOverride('closed')
    void queryClient.invalidateQueries({ queryKey: ['mcp-messages'] })
    void queryClient.invalidateQueries({ queryKey: ['commercial'] })
    void queryClient.invalidateQueries({ queryKey: ['customers'] })
    void queryClient.invalidateQueries({ queryKey: ['opportunities'] })
    void queryClient.invalidateQueries({ queryKey: ['follow-ups'] })
    void queryClient.invalidateQueries({ queryKey: ['approvals'] })
    void queryClient.invalidateQueries({ queryKey: ['agent-runs'] })
    void queryClient.invalidateQueries({ queryKey: ['leads'] })
  }

  const busy = approveMutation.isPending || rejectMutation.isPending
  const actionsDisabled = isGuest || busy || verifyingStatus || verificationFailed
  const mutationError = approveMutation.error ?? rejectMutation.error
  const rawEntries = Object.entries(action.preview ?? {}).filter(([, v]) => v !== null && v !== undefined && String(v).trim() !== '')
  const scalarEntries = rawEntries.filter(([, v]) => !Array.isArray(v))
  const tableEntries = rawEntries.flatMap(([label, v]) => {
    if (!Array.isArray(v)) return []
    const rows = v.filter((item): item is Record<string, unknown> => Boolean(item) && typeof item === 'object' && !Array.isArray(item))
    return rows.length > 0 ? [{ label, rows }] : []
  })
  const hasBatchTable = tableEntries.length > 0

  return (
    <>
      <section className={`mcp-inline-approval ${pending ? 'is-pending' : 'is-resolved'}`} aria-label="写入操作人工审核">
        <header>
          <span>
            <ShieldCheck size={17} />
            {pending ? '写入操作待人工审核' : writeActionStatusLabel(action.status)}
          </span>
          <em className={`risk-label ${action.riskLevel === 'HIGH' ? 'risk-high' : 'risk-medium'}`}>
            写入需确认
          </em>
        </header>
        <strong>{action.title}</strong>
        <p>{action.summary}</p>
        {scalarEntries.length > 0 ? (
          <dl>
            {scalarEntries.map(([label, value]) => (
              <div key={label}><dt>{label}</dt><dd>{String(value)}</dd></div>
            ))}
          </dl>
        ) : null}
        {tableEntries.map(({ label, rows }) => (
          <WritePreviewTable key={label} label={label} rows={rows} />
        ))}
        {pending ? (
          <div className="mcp-inline-approval-actions">
            {verificationFailed ? (
              <button type="button" className="button button-secondary" disabled={verifyingStatus} onClick={() => void query.refetch()}>
                重新核验状态
              </button>
            ) : null}
            <button type="button" className="button button-secondary" disabled={actionsDisabled} onClick={() => setModalOverride('open')}>
              弹窗核对详情
            </button>
            <button type="button" className="button button-secondary" disabled={actionsDisabled} onClick={() => rejectMutation.mutate()}>
              <X size={15} />拒绝写入
            </button>
            <button type="button" className="button button-primary" disabled={actionsDisabled} onClick={() => approveMutation.mutate()}>
              {approveMutation.isPending ? <CircleNotch size={15} className="mcp-spin" /> : <Check size={15} />}
              {verifyingStatus ? '核验状态中…' : '确认并写入系统'}
            </button>
          </div>
        ) : (
          <p className={`mcp-inline-approval-result is-${action.status === 'APPROVED' ? 'success' : 'error'}`}>
            {action.resultSummary || (action.status === 'APPROVED' ? '已人工批准并写入系统。' : '已拒绝，未修改系统数据。')}
          </p>
        )}
        {verificationError ? <p className="mcp-inline-approval-error" role="alert">状态核验失败：{verificationError}</p> : null}
        {mutationError ? <p className="mcp-inline-approval-error" role="alert">{mutationError.message}</p> : null}
      </section>

      {modalOpen ? (
        <div className="admin-modal-backdrop" role="presentation" onClick={() => !busy && setModalOverride('closed')}>
          <section
            className={`admin-modal agent-write-review-modal${hasBatchTable ? ' is-wide' : ''}`}
            role="dialog"
            aria-modal="true"
            aria-label="自主 Agent 写入操作人工审核"
            onClick={(event) => event.stopPropagation()}
          >
            <header>
              <span className="drawer-title-icon"><ShieldCheck size={20} /></span>
              <div>
                <h2>写入操作人工审核</h2>
                <p>自主 Agent 默认仅可自动读取系统数据，以下写入需您确认后才生效。</p>
              </div>
              <button type="button" className="icon-button" aria-label="关闭审核弹窗" disabled={busy} onClick={() => setModalOverride('closed')}>
                <X size={18} />
              </button>
            </header>
            <div className="agent-write-review-body">
              <div className="agent-write-review-summary">
                <strong>{action.title}</strong>
                <p>{action.summary}</p>
              </div>
              {scalarEntries.length > 0 ? (
                <dl className="agent-write-preview-grid">
                  {scalarEntries.map(([label, value]) => (
                    <div key={label}>
                      <dt>{label}</dt>
                      <dd>{String(value)}</dd>
                    </div>
                  ))}
                </dl>
              ) : null}
              {tableEntries.map(({ label, rows }) => (
                <WritePreviewTable key={label} label={label} rows={rows} />
              ))}
              {mutationError ? <p className="admin-form-error" role="alert">{mutationError.message}</p> : null}
            </div>
            <footer className="agent-write-review-footer">
              <button type="button" className="button button-secondary" disabled={actionsDisabled} onClick={() => rejectMutation.mutate()}>
                <X size={15} />拒绝写入
              </button>
              <button type="button" className="button button-primary" disabled={actionsDisabled} onClick={() => approveMutation.mutate()}>
                {approveMutation.isPending ? <CircleNotch size={15} className="mcp-spin" /> : <Check size={15} />}
                确认并写入系统
              </button>
            </footer>
          </section>
        </div>
      ) : null}
    </>
  )
}

function WritePreviewTable({ label, rows }: { label: string; rows: Record<string, unknown>[] }) {
  const columns = Array.from(new Set(rows.flatMap((row) => Object.keys(row))))
  if (columns.length === 0) return null
  return (
    <div className="agent-write-preview-table-block">
      <div className="agent-write-preview-table-label">{label}（共 {rows.length} 条）</div>
      <div className="agent-write-preview-table-wrap">
        <table className="agent-write-preview-table">
          <thead>
            <tr>
              <th>#</th>
              {columns.map((col) => <th key={col}>{col}</th>)}
            </tr>
          </thead>
          <tbody>
            {rows.map((row, idx) => (
              <tr key={idx}>
                <td>{idx + 1}</td>
                {columns.map((col) => (
                  <td key={col}>{row[col] == null || row[col] === '' ? '—' : String(row[col])}</td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}

function dataPendingWriteActions(data?: Record<string, unknown>): AgentPendingWriteAction[] {
  if (!data || !Array.isArray(data.pendingWriteActions)) return []
  return data.pendingWriteActions.flatMap((item) => {
    if (!item || typeof item !== 'object') return []
    const record = item as Record<string, unknown>
    if (typeof record.id !== 'string' || typeof record.title !== 'string') return []
    return [{
      id: record.id,
      toolName: typeof record.toolName === 'string' ? record.toolName : '',
      title: record.title,
      summary: typeof record.summary === 'string' ? record.summary : '',
      riskLevel: typeof record.riskLevel === 'string' ? record.riskLevel : 'MEDIUM',
      preview: record.preview && typeof record.preview === 'object' ? (record.preview as Record<string, unknown>) : {},
      status: (record.status === 'APPROVED' || record.status === 'REJECTED' || record.status === 'FAILED' ? record.status : 'PENDING'),
      resultSummary: typeof record.resultSummary === 'string' ? record.resultSummary : null,
      createdAt: typeof record.createdAt === 'string' ? record.createdAt : null,
      decidedAt: typeof record.decidedAt === 'string' ? record.decidedAt : null,
      expiresAt: typeof record.expiresAt === 'string' ? record.expiresAt : null,
    }]
  })
}

function writeActionStatusLabel(status: AgentPendingWriteAction['status']) {
  if (status === 'APPROVED') return '已人工批准并写入'
  if (status === 'REJECTED') return '已人工拒绝写入'
  if (status === 'FAILED') return '写入执行失败'
  return '写入操作待人工审核'
}

function ThinkingSkeleton({ title }: { title: string }) {
  return (
    <div className="mcp-thinking-skeleton" aria-label={title}>
      <strong>{title}<i /><i /><i /></strong>
      <span />
      <span />
      <span />
    </div>
  )
}

function InlineApproval({ approvalId }: { approvalId: string }) {
  const isGuest = useIsGuest()
  const queryClient = useQueryClient()
  const query = useQuery({
    queryKey: ['approval', approvalId],
    queryFn: () => getApproval(approvalId),
    staleTime: 0,
    refetchOnMount: 'always',
  })
  const approveMutation = useMutation({
    mutationFn: approveApproval,
    onSuccess: (approval) => finishDecision(approval),
    onError: () => {
      void queryClient.invalidateQueries({ queryKey: ['approval', approvalId] })
    },
  })
  const rejectMutation = useMutation({
    mutationFn: rejectApproval,
    onSuccess: (approval) => finishDecision(approval),
    onError: () => {
      void queryClient.invalidateQueries({ queryKey: ['approval', approvalId] })
    },
  })

  function finishDecision(approval: Approval) {
    queryClient.setQueryData(['approval', approvalId], approval)
    void queryClient.invalidateQueries({ queryKey: ['approvals'] })
    void queryClient.invalidateQueries({ queryKey: ['agent-runs'] })
    void queryClient.invalidateQueries({ queryKey: ['follow-ups'] })
    void queryClient.invalidateQueries({ queryKey: ['customers'] })
  }

  if (query.isPending) {
    return <section className="mcp-inline-approval is-loading"><CircleNotch size={16} className="mcp-spin" />正在读取审批状态</section>
  }
  if (query.isError || !query.data) {
    return <section className="mcp-inline-approval is-error"><WarningCircle size={16} />审批状态暂时无法读取，请稍后重试</section>
  }

  const approval = query.data
  const pending = approval.status === 'PENDING'
  const busy = approveMutation.isPending || rejectMutation.isPending
  const mutationError = approveMutation.error ?? rejectMutation.error
  const to = previewText(approval.preview.to)
  const subject = previewText(approval.preview.subject)
  const body = previewText(approval.preview.body)
  const attachments = previewAttachments(approval.preview.attachments)
  return (
    <section className={`mcp-inline-approval ${pending ? 'is-pending' : 'is-resolved'}`} aria-label="聊天内审批">
      <header>
        <span><ShieldCheck size={17} />{pending ? '高风险操作待确认' : approvalStatusLabel(approval.status)}</span>
        <em className={`risk-label ${approval.riskLevel === 'HIGH' ? 'risk-high' : approval.riskLevel === 'MEDIUM' ? 'risk-medium' : 'risk-low'}`}>{riskText(approval.riskLevel)}风险</em>
      </header>
      <strong>{actionLabel(approval.actionType)} · {approval.customerName}</strong>
      <p>{approval.reason}</p>
      {approval.actionType === 'SEND_EMAIL' ? (
        <dl>
          <div><dt><EnvelopeSimple size={14} />收件人</dt><dd>{to ?? '未解析'}</dd></div>
          <div><dt>主题</dt><dd>{subject ?? '(无主题)'}</dd></div>
          {body ? <div><dt>正文</dt><dd className="mcp-inline-email-body">{body}</dd></div> : null}
          <div><dt>附件</dt><dd>{attachments.length ? attachments.map((item) => item.name).join('、') : '无附件'}</dd></div>
        </dl>
      ) : null}
      {pending ? (
        <div className="mcp-inline-approval-actions">
          <button type="button" className="button button-secondary" disabled={isGuest || busy} onClick={() => rejectMutation.mutate(approval)}><X size={15} />拒绝</button>
          <button type="button" className="button button-primary" disabled={isGuest || busy} onClick={() => approveMutation.mutate(approval)}>
            {approveMutation.isPending ? <CircleNotch size={15} className="mcp-spin" /> : <Check size={15} />}
            {approval.actionType === 'SEND_EMAIL' ? '批准并发送' : '批准并执行'}
          </button>
        </div>
      ) : (
        <p className={`mcp-inline-approval-result is-${approvalResultTone(approval)}`}>{approvalResultText(approval)}</p>
      )}
      {mutationError ? <p className="mcp-inline-approval-error" role="alert">{mutationError.message}</p> : null}
    </section>
  )
}

function dataApprovalIds(data?: Record<string, unknown>) {
  if (!data) return []
  const ids: string[] = []
  if (typeof data.approvalId === 'string') ids.push(data.approvalId)
  if (Array.isArray(data.approvals)) {
    data.approvals.forEach((item) => {
      if (!item || typeof item !== 'object') return
      const id = (item as Record<string, unknown>).id
      if (typeof id === 'string') ids.push(id)
    })
  }
  return [...new Set(ids)]
}

function previewText(value: unknown) {
  return typeof value === 'string' || typeof value === 'number' ? String(value) : null
}

function previewAttachments(value: unknown) {
  if (!Array.isArray(value)) return []
  return value.flatMap((item) => {
    if (!item || typeof item !== 'object') return []
    const record = item as Record<string, unknown>
    const id = previewText(record.id)
    const name = previewText(record.name)
    return id && name ? [{ id, name }] : []
  })
}

function actionLabel(value: string) {
  if (value === 'SEND_EMAIL') return '发送邮件'
  if (value === 'CREATE_CRM_TASK') return '创建 CRM 任务'
  if (value === 'CREATE_INTERNAL_FOLLOW_UP') return '创建跟进任务'
  return value
}

function approvalStatusLabel(value: string) {
  if (value === 'APPROVED') return '审批已通过'
  if (value === 'REJECTED') return '审批已拒绝'
  if (value === 'EXPIRED') return '审批已过期'
  return '审批已处理'
}

function riskText(value: string) {
  if (value === 'HIGH') return '高'
  if (value === 'MEDIUM') return '中'
  return '低'
}

function approvalResultTone(approval: Approval) {
  if (approval.status === 'REJECTED' || approval.status === 'EXPIRED' || approval.actionStatus === 'FAILED') return 'error'
  if (approval.actionStatus === 'SUCCEEDED') return 'success'
  return 'pending'
}

function approvalResultText(approval: Approval) {
  if (approval.status === 'REJECTED') return '已拒绝，相关动作不会执行。'
  if (approval.status === 'EXPIRED') return '审批已过期，未执行相关动作。'
  if (approval.actionStatus === 'FAILED') return `审批已通过，但执行失败：${approval.failureMessage ?? '请检查配置后重新发起。'}`
  if (approval.actionStatus === 'SUCCEEDED') return approval.actionType === 'SEND_EMAIL' ? '审批已通过，邮件发送成功。' : '审批已通过，业务动作执行成功。'
  return '审批已通过，动作正在执行。'
}

function modelStatusLabel(status?: string) {
  if (status === 'READY') return '可用'
  if (status === 'MISSING_API_KEY') return '未配置 Key'
  if (status === 'ENCRYPTION_KEY_UNAVAILABLE') return '密钥不可解密'
  return status ?? '-'
}

function percentage(value: number, total: number) {
  if (!Number.isFinite(value) || !Number.isFinite(total) || total <= 0) return 0
  return Math.max(0, Math.min(100, Math.round((value / total) * 100)))
}
