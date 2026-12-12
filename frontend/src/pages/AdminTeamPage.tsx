import { ArrowRight, Buildings, Check, CheckCircle, ClockCounterClockwise, GearSix, Key, Plus, ShieldCheck, Sparkle, UsersThree, X } from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import {
  createTeam,
  getTeam,
  getTeamTokenBudget,
  redeemTeamLicense,
  updateTeam,
  updateTeamTokenBudget,
  type AdminTeam,
  type CreateTeamInput,
  type TeamTokenBudget,
} from '../api/admin-api'
import * as authApi from '../api/auth-api'
import { type AuthWorkspace } from '../api/auth-api'
import { getAiModelStatus } from '../api/ai-settings-api'
import { formatCompactNumber } from '../components/assistant/assistant-session'
import { SelectField } from '../components/forms/SelectField'

const timezoneOptions = [
  { value: 'Asia/Shanghai', label: '中国标准时间（上海）' },
  { value: 'Asia/Singapore', label: '新加坡时间' },
  { value: 'Asia/Tokyo', label: '日本标准时间（东京）' },
  { value: 'Europe/London', label: '英国时间（伦敦）' },
  { value: 'America/New_York', label: '美国东部时间（纽约）' },
  { value: 'UTC', label: '协调世界时（UTC）' },
]

const localeOptions = [
  { value: 'zh-CN', label: '简体中文' },
  { value: 'en-US', label: 'English (US)' },
]

const planOptions = [
  { value: 'STARTER', label: '标准版（STARTER）' },
  { value: 'PRO', label: '专业版（PRO）' },
  { value: 'SVIP', label: '企业 SVIP（Agent模式 + 智能客服）' },
]

const roleLabels: Record<string, string> = {
  OWNER: '团队所有者',
  ADMIN: '管理员',
  MANAGER: '主管',
  SALES: '销售',
  VIEWER: '只读成员',
}

export function AdminTeamPage() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [createOpen, setCreateOpen] = useState(false)
  const [workspaceError, setWorkspaceError] = useState('')
  const query = useQuery({ queryKey: ['admin-team'], queryFn: getTeam })
  const budgetQuery = useQuery({ queryKey: ['team-token-budget'], queryFn: getTeamTokenBudget })
  const modelQuery = useQuery({ queryKey: ['ai-model-status'], queryFn: getAiModelStatus })
  const workspacesQuery = useQuery<AuthWorkspace[]>({
    queryKey: ['auth-workspaces'],
    queryFn: () => typeof authApi.getMyWorkspaces === 'function'
      ? authApi.getMyWorkspaces()
      : Promise.resolve([]),
    retry: false,
  })

  const switchMutation = useMutation({
    mutationFn: async ({ organizationId, redirectTo }: { organizationId: string; redirectTo?: string }) => {
      const nextSession = await authApi.switchWorkspace(organizationId)
      return { nextSession, redirectTo }
    },
    onSuccess: async ({ nextSession, redirectTo }) => {
      setWorkspaceError('')
      queryClient.setQueryData(['auth-session'], nextSession)
      await queryClient.invalidateQueries({
        predicate: (item) => item.queryKey[0] !== 'auth-session',
      })
      if (redirectTo) {
        navigate(redirectTo)
      }
    },
    onError: (error) => {
      setWorkspaceError(error instanceof Error ? error.message : '切换团队失败，请稍后重试')
    },
  })

  const workspaces = workspacesQuery.data ?? []

  return (
    <section className="module-page admin-page">
      <header className="page-heading module-heading">
        <div>
          <p className="eyebrow">管理员控制台</p>
          <h1>团队管理</h1>
          <p>创建并切换多个独立团队工作区，维护当前团队资料、AI Token 总预算与套餐边界。</p>
        </div>
        <div className="page-actions">
          <button
            className="button button-primary"
            type="button"
            onClick={() => setCreateOpen(true)}
          >
            <Plus size={16} aria-hidden />
            <span>创建新团队</span>
          </button>
        </div>
      </header>

      <section className="surface admin-workspaces-card">
        <div className="panel-header">
          <div>
            <h2>我的团队工作区</h2>
            <p>每个团队的客户、商机、知识库、成员与 AI 配置完全隔离，点击即可切换当前工作区。</p>
          </div>
          <span className="count-label">{workspaces.length || 1} 个团队</span>
        </div>
        {workspaceError ? <p className="admin-form-error admin-workspace-alert">{workspaceError}</p> : null}
        {workspacesQuery.isError ? (
          <p className="admin-workspace-fallback-note" role="status">
            当前仅展示本工作区（后端多团队接口尚未就绪，重启服务端后自动加载全部团队列表）。
          </p>
        ) : null}
        {workspacesQuery.isPending && !workspacesQuery.isError ? <div className="audit-state">正在读取团队列表…</div> : null}
        {(!workspacesQuery.isPending || workspacesQuery.isError) && workspaces.length === 0 && query.data ? (
          <div className="admin-workspace-grid">
            <article className="admin-workspace-tile is-current">
              <div className="admin-workspace-tile-top">
                <span className="workspace-avatar">{query.data.name.slice(0, 1)}</span>
                <div className="admin-workspace-tile-head">
                  <strong>{query.data.name}</strong>
                  <small>{query.data.slug}</small>
                </div>
                <span className="admin-plan-pill">{query.data.planCode}</span>
              </div>
              <div className="admin-workspace-tile-foot">
                <span>{query.data.totalMembers} 名成员 · {query.data.timezone}</span>
                <div className="admin-workspace-tile-actions">
                  <Link className="button button-secondary admin-workspace-enter-btn" to="/app/admin/members">
                    管理成员
                  </Link>
                </div>
              </div>
            </article>
          </div>
        ) : null}
        {workspaces.length > 0 ? (
          <div className="admin-workspace-grid">
            {workspaces.map((ws) => {
              const isCurrent = ws.current || ws.id === query.data?.id
              const isSwitching = switchMutation.isPending && switchMutation.variables?.organizationId === ws.id
              const canManageMembers = ws.role === 'OWNER' || ws.role === 'ADMIN'
              return (
                <article key={ws.id} className={`admin-workspace-tile${isCurrent ? ' is-current' : ''}`}>
                  <div className="admin-workspace-tile-top">
                    <span className="workspace-avatar">{ws.name.slice(0, 1)}</span>
                    <div className="admin-workspace-tile-head">
                      <strong>{ws.name}</strong>
                      <small>{ws.slug}</small>
                    </div>
                    <span className="admin-plan-pill">{ws.planCode}</span>
                  </div>
                  <div className="admin-workspace-tile-foot">
                    <span className="admin-workspace-tile-meta">
                      {roleLabels[ws.role] ?? ws.role} · {ws.totalMembers} 人
                      {isCurrent ? <em className="admin-workspace-current-dot"><Check size={12} aria-hidden />当前</em> : null}
                    </span>
                    <div className="admin-workspace-tile-actions">
                      {canManageMembers ? (
                        <button
                          className="button button-secondary admin-workspace-enter-btn"
                          type="button"
                          disabled={switchMutation.isPending}
                          onClick={() => {
                            if (isCurrent) {
                              navigate('/app/admin/members')
                              return
                            }
                            switchMutation.mutate({ organizationId: ws.id, redirectTo: '/app/admin/members' })
                          }}
                        >
                          管理成员
                        </button>
                      ) : null}
                      {!isCurrent ? (
                        <button
                          className="button button-secondary admin-workspace-enter-btn"
                          type="button"
                          disabled={switchMutation.isPending}
                          onClick={() => switchMutation.mutate({ organizationId: ws.id })}
                        >
                          {isSwitching ? '切换中…' : '进入工作区'}
                        </button>
                      ) : null}
                    </div>
                  </div>
                </article>
              )
            })}
          </div>
        ) : null}
      </section>

      <section className="admin-metric-grid">
        <Metric icon={UsersThree} label="团队成员" value={query.data?.totalMembers} note="不包含已离开成员" />
        <Metric icon={CheckCircle} label="活跃账号" value={query.data?.activeMembers} note="当前可以登录系统" />
        <Metric icon={ShieldCheck} label="管理员" value={query.data?.adminMembers} note="所有者与管理员" />
        <Metric
          icon={Sparkle}
          label="AI Token 总额"
          value={budgetQuery.data?.totalTokens == null ? '未设置' : formatCompactNumber(budgetQuery.data.totalTokens)}
          note={budgetQuery.data?.unallocatedTokens == null ? '待配置总预算' : `待分配 ${formatCompactNumber(budgetQuery.data.unallocatedTokens)}`}
        />
      </section>

      <div className="admin-team-layout">
        <div className="admin-team-primary">
          <section className="surface admin-team-card">
            <div className="panel-header"><div><h2>当前团队资料</h2><p>这些信息用于工作区展示和业务时间计算。</p></div><span className="drawer-title-icon"><Buildings size={19} /></span></div>
            {query.isPending ? <div className="audit-state">正在读取团队配置…</div> : null}
            {query.isError ? <div className="audit-state is-error">{query.error.message}</div> : null}
            {query.data ? <TeamSettingsForm key={query.data.updatedAt} team={query.data} /> : null}
          </section>

          <section className="surface admin-budget-card">
            <div className="panel-header">
              <div><h2>团队 AI Token 预算总控</h2><p>先设置团队总预算，再在成员管理页按角色与业务量分配个人额度。</p></div>
              <span className="drawer-title-icon"><Sparkle size={19} /></span>
            </div>
            {budgetQuery.isPending ? <div className="audit-state">正在读取 Token 预算…</div> : null}
            {budgetQuery.isError ? <div className="audit-state is-error">{budgetQuery.error.message}</div> : null}
            {budgetQuery.data ? <TeamBudgetForm budget={budgetQuery.data} /> : null}
          </section>
        </div>

        <aside className="admin-team-rail">
          {query.data ? <TeamLicenseRedeemCard team={query.data} /> : null}

          <section className="surface admin-policy-card">
            <h2>权限边界与套餐</h2>
            <div><ShieldCheck size={18} /><span><strong>团队所有者</strong><small>可以创建团队、任命管理员、管理所有成员与团队配置。</small></span></div>
            <div><ShieldCheck size={18} /><span><strong>管理员</strong><small>可以管理普通成员，但不能修改所有者或其他管理员。</small></span></div>
            <div><UsersThree size={18} /><span><strong>多团队隔离</strong><small>同一账号可加入多个团队，点击左侧工作区菜单或本页列表即可无缝切换。</small></span></div>
            <div><ShieldCheck size={18} /><span><strong>Agent模式与智能客服权限</strong><small>{query.data?.planCode === 'SVIP' ? '当前为企业 SVIP 团队，已完整开通 Agent 模式与 Telegram / 飞书智能客服能力。' : '轻辅助 MCP 助手全员可用；Agent 模式与智能客服（Telegram / 飞书）仅向企业 SVIP 团队开放，非 SVIP 团队仅可预览界面。'}</small></span></div>
          </section>

          <section className="surface admin-policy-card">
            <h2>治理状态与快捷入口</h2>
            <div>
              <Sparkle size={18} />
              <span>
                <strong>AI 模型通道 · {modelQuery.data?.ready ? '已就绪' : '待检查'}</strong>
                <small>{modelQuery.data ? `${modelQuery.data.model}（${modelQuery.data.status}）` : '正在检查模型配置…'}</small>
              </span>
            </div>
            <nav className="admin-quick-links" aria-label="管理员快捷入口">
              <Link to="/app/admin/members"><UsersThree size={15} /><span>成员管理与额度分配</span><ArrowRight size={14} /></Link>
              <Link to="/app/audit-logs"><ClockCounterClockwise size={15} /><span>操作审计日志与导出</span><ArrowRight size={14} /></Link>
              <Link to="/app/settings"><GearSix size={15} /><span>模型与企业收发信配置</span><ArrowRight size={14} /></Link>
            </nav>
          </section>
        </aside>
      </div>

      {createOpen ? (
        <CreateTeamModal
          defaultPlanCode={query.data?.planCode === 'SVIP' ? 'SVIP' : 'STARTER'}
          onClose={() => setCreateOpen(false)}
          onCreated={async (createdTeam, switchNow) => {
            setCreateOpen(false)
            if (switchNow && typeof authApi.switchWorkspace === 'function') {
              await switchMutation.mutateAsync({ organizationId: createdTeam.id })
              return
            }
            await queryClient.invalidateQueries({ queryKey: ['auth-workspaces'] })
          }}
        />
      ) : null}
    </section>
  )
}

function TeamLicenseRedeemCard({ team }: { team: AdminTeam }) {
  const queryClient = useQueryClient()
  const [code, setCode] = useState('')
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')

  const mutation = useMutation({
    mutationFn: (rawCode: string) => redeemTeamLicense(rawCode),
    onSuccess: async (res) => {
      setCode('')
      setError('')
      setMessage(res.message)
      await queryClient.invalidateQueries({ queryKey: ['admin-team'] })
      await queryClient.invalidateQueries({ queryKey: ['auth-workspaces'] })
      await queryClient.invalidateQueries({ queryKey: ['mcp-capabilities'] })
    },
    onError: (err) => {
      setMessage('')
      setError(err instanceof Error ? err.message : '激活失败，请检查激活码')
    },
  })

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    if (!code.trim()) return
    mutation.mutate(code.trim())
  }

  const expiryText = team.planExpiresAt
    ? `有效期至 ${new Date(team.planExpiresAt).toLocaleDateString('zh-CN')}`
    : '永久有效'

  return (
    <section className="surface admin-policy-card">
      <h2>套餐激活码兑换</h2>
      <div>
        <Key size={18} />
        <span>
          <strong>当前套餐：{team.planCode}</strong>
          <small>{expiryText} · 席位上限 {team.maxMembers ?? 50} 人</small>
        </span>
      </div>
      <form onSubmit={handleSubmit} style={{ display: 'grid', gap: 8, marginTop: 10 }}>
        <input
          type="text"
          aria-label="套餐激活码"
          placeholder="输入激活码，如 SVIP-XXXX-XXXX-XXXX"
          value={code}
          onChange={(e) => setCode(e.target.value)}
          maxLength={64}
        />
        <button
          type="submit"
          className="button button-primary"
          disabled={mutation.isPending || !code.trim()}
        >
          {mutation.isPending ? '正在核销…' : '立即激活 / 续期'}
        </button>
      </form>
      {message ? <p className="admin-form-success" role="status">{message}</p> : null}
      {error ? <p className="admin-form-error" role="alert">{error}</p> : null}
    </section>
  )
}

function CreateTeamModal({
  defaultPlanCode,
  onClose,
  onCreated,
}: {
  defaultPlanCode: 'STARTER' | 'PRO' | 'SVIP'
  onClose: () => void
  onCreated: (team: AdminTeam, switchNow: boolean) => Promise<void>
}) {
  const [name, setName] = useState('')
  const [slug, setSlug] = useState('')
  const [timezone, setTimezone] = useState('Asia/Shanghai')
  const [locale, setLocale] = useState('zh-CN')
  const [planCode, setPlanCode] = useState<'STARTER' | 'PRO' | 'SVIP'>(defaultPlanCode)
  const [switchImmediately, setSwitchImmediately] = useState(true)

  const mutation = useMutation({
    mutationFn: () => {
      const payload: CreateTeamInput = {
        name: name.trim(),
        timezone,
        locale,
        planCode,
      }
      if (slug.trim()) {
        payload.slug = slug.trim().toLowerCase()
      }
      return createTeam(payload)
    },
    onSuccess: async (createdTeam) => {
      await onCreated(createdTeam, switchImmediately)
    },
  })

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!name.trim()) return
    mutation.mutate()
  }

  return (
    <div className="admin-modal-backdrop" role="presentation" onClick={onClose}>
      <section
        className="admin-modal admin-team-create-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="create-team-modal-title"
        onClick={(event) => event.stopPropagation()}
      >
        <header>
          <div>
            <h2 id="create-team-modal-title">创建新团队工作区</h2>
            <p>您将成为新团队的所有者（OWNER），拥有完全独立的客户、知识库与成员空间。</p>
          </div>
          <button className="icon-button" type="button" onClick={onClose} aria-label="关闭创建团队弹窗">
            <X size={18} />
          </button>
        </header>

        <form className="admin-team-form admin-team-create-form" onSubmit={handleSubmit}>
          <label>
            <span>团队名称</span>
            <input
              required
              autoFocus
              maxLength={200}
              placeholder="例如：华东大区销售团队 / 和成科技营销部"
              value={name}
              onChange={(event) => setName(event.target.value)}
            />
          </label>
          <label>
            <span>工作区标识（可选）</span>
            <input
              maxLength={64}
              placeholder="留空自动生成；支持小写字母、数字和连字符，如 east-china-sales"
              value={slug}
              onChange={(event) => setSlug(event.target.value)}
            />
            <small>用于唯一识别租户工作区，创建后不可修改。</small>
          </label>
          <div className="admin-team-create-row">
            <div className="admin-form-field">
              <span>业务时区</span>
              <SelectField value={timezone} onChange={setTimezone} ariaLabel="新团队业务时区" options={timezoneOptions} />
            </div>
            <div className="admin-form-field">
              <span>默认语言</span>
              <SelectField value={locale} onChange={setLocale} ariaLabel="新团队默认语言" options={localeOptions} />
            </div>
          </div>
          <div className="admin-form-field">
            <span>团队套餐</span>
            <SelectField
              value={planCode}
              onChange={(val) => setPlanCode(val as 'STARTER' | 'PRO' | 'SVIP')}
              ariaLabel="新团队套餐"
              options={planOptions}
            />
          </div>
          <label className="admin-team-switch-check">
            <input
              type="checkbox"
              checked={switchImmediately}
              onChange={(event) => setSwitchImmediately(event.target.checked)}
            />
            <span>创建完成后立即切换进入该团队工作区</span>
          </label>
          {mutation.isError ? <p className="admin-form-error">{mutation.error.message}</p> : null}
          <div className="settings-form-actions">
            <button className="button button-secondary" type="button" onClick={onClose} disabled={mutation.isPending}>
              取消
            </button>
            <button className="button button-primary" type="submit" disabled={mutation.isPending || !name.trim()}>
              {mutation.isPending ? '创建中…' : '创建团队'}
            </button>
          </div>
        </form>
      </section>
    </div>
  )
}

function TeamSettingsForm({ team }: { team: AdminTeam }) {
  const queryClient = useQueryClient()
  const [name, setName] = useState(team.name)
  const [timezone, setTimezone] = useState(team.timezone)
  const [locale, setLocale] = useState(team.locale)
  const mutation = useMutation({
    mutationFn: () => updateTeam({ name: name.trim(), timezone, locale }),
    onSuccess: async (updatedTeam) => {
      queryClient.setQueryData(['admin-team'], updatedTeam)
      queryClient.setQueryData(['auth-session'], (prev: authApi.AuthSession | undefined) => (
        prev ? { ...prev, organizationName: updatedTeam.name } : prev
      ))
      await queryClient.invalidateQueries({ queryKey: ['auth-workspaces'] })
      if (typeof authApi.switchWorkspace === 'function') {
        try {
          const refreshed = await authApi.switchWorkspace(updatedTeam.id)
          queryClient.setQueryData(['auth-session'], refreshed)
        }
        catch {
          // 若当前环境未启用会话刷新则保留已更新的本地名称。
        }
      }
    },
  })

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    mutation.mutate()
  }

  return (
    <form className="admin-team-form" onSubmit={submit}>
      <label><span>团队名称</span><input required maxLength={200} value={name} onChange={(event) => setName(event.target.value)} /></label>
      <label><span>工作区标识</span><input value={team.slug} disabled /><small>标识创建后不可修改，用于稳定识别租户。</small></label>
      <div className="admin-form-field"><span>业务时区</span><SelectField value={timezone} onChange={setTimezone} ariaLabel="业务时区" options={timezoneOptions} /><small>影响日报边界、跟进时间和数据统计，不依赖服务器所在国家。</small></div>
      <div className="admin-form-field"><span>默认语言</span><SelectField value={locale} onChange={setLocale} ariaLabel="默认语言" options={localeOptions} /></div>
      {mutation.isError ? <p className="admin-form-error">{mutation.error.message}</p> : null}
      <div className="settings-form-actions"><span className="model-test-result">{mutation.isSuccess ? '团队配置已保存，侧栏工作区名称已同步更新。' : `当前套餐：${team.planCode}`}</span><button className="button button-primary" type="submit" disabled={mutation.isPending || !name.trim()}>{mutation.isPending ? '保存中…' : '保存团队设置'}</button></div>
    </form>
  )
}

function TeamBudgetForm({ budget }: { budget: TeamTokenBudget }) {
  const queryClient = useQueryClient()
  const [totalInput, setTotalInput] = useState<string | null>(null)
  const [embeddingTotalInput, setEmbeddingTotalInput] = useState<string | null>(null)
  const value = totalInput ?? (budget.totalTokens == null ? '' : String(budget.totalTokens))
  const invalid = !/^\d+$/.test(value) || Number(value) > 1_000_000_000_000
    || !Number.isSafeInteger(Number(value)) || Number(value) < budget.allocatedTokens

  const embeddingValue = embeddingTotalInput ?? (budget.embeddingTotalTokens == null ? '' : String(budget.embeddingTotalTokens))
  const embeddingAllocated = budget.embeddingAllocatedTokens ?? 0
  const embeddingInvalid = embeddingValue.trim() !== '' && (
    !/^\d+$/.test(embeddingValue.trim()) || Number(embeddingValue) > 1_000_000_000_000
    || !Number.isSafeInteger(Number(embeddingValue)) || Number(embeddingValue) < embeddingAllocated
  )

  const mutation = useMutation({
    mutationFn: () => updateTeamTokenBudget(Number(value)),
    onSuccess: async (updated) => {
      queryClient.setQueryData(['team-token-budget'], updated)
      setTotalInput(null)
      await queryClient.invalidateQueries({ queryKey: ['ai-model-status'] })
    },
  })

  const embeddingMutation = useMutation({
    mutationFn: () => updateTeamTokenBudget({
      totalTokens: budget.totalTokens ?? Number(value || 0),
      embeddingTotalTokens: embeddingValue.trim() === '' ? null : Number(embeddingValue),
      updateEmbeddingBudget: true,
    }),
    onSuccess: async (updated) => {
      queryClient.setQueryData(['team-token-budget'], updated)
      setEmbeddingTotalInput(null)
      await queryClient.invalidateQueries({ queryKey: ['ai-model-status'] })
    },
  })

  const percent = budget.totalTokens && budget.totalTokens > 0
    ? Math.min(100, Math.round((budget.allocatedTokens / budget.totalTokens) * 100))
    : 0
  const embeddingPercent = budget.embeddingTotalTokens && budget.embeddingTotalTokens > 0
    ? Math.min(100, Math.round((embeddingAllocated / budget.embeddingTotalTokens) * 100))
    : 0

  return (
    <div className="admin-budget-body">
      <div className="admin-budget-subsection">
        <strong>普通对话模型预算（MCP 助手与知识问答）</strong>
        <div className="mcp-token-budget-stats" aria-label="团队 Token 预算统计">
          <span>总额 <strong>{budget.totalTokens == null ? '未设置' : formatCompactNumber(budget.totalTokens)}</strong></span>
          <span>已分配 <strong>{formatCompactNumber(budget.allocatedTokens)}</strong></span>
          <span>待分配 <strong>{budget.unallocatedTokens == null ? '—' : formatCompactNumber(budget.unallocatedTokens)}</strong></span>
        </div>
        <progress className="admin-budget-progress" max={100} value={percent} aria-label={`已分配比例 ${percent}%`} />
        <form
          className="admin-inline-form"
          onSubmit={(event) => {
            event.preventDefault()
            if (!invalid) mutation.mutate()
          }}
        >
          <input
            aria-label="团队 Token 总额"
            inputMode="numeric"
            placeholder="输入团队普通模型 Token 总额，例如 500000"
            value={value}
            onChange={(event) => setTotalInput(event.target.value)}
          />
          <button className="button button-primary" type="submit" disabled={invalid || mutation.isPending}>
            {mutation.isPending ? '保存中…' : '保存总额'}
          </button>
        </form>
        {mutation.isError ? <p className="admin-form-error">{mutation.error.message}</p> : null}
        {mutation.isSuccess ? <p className="admin-form-success">团队 Token 总额已更新。</p> : null}
      </div>

      <div className="admin-budget-subsection">
        <strong>向量模型预算（知识库文档向量化与语义检索）</strong>
        <div className="mcp-token-budget-stats" aria-label="团队向量模型 Token 预算统计">
          <span>向量总额 <strong>{budget.embeddingTotalTokens == null ? '未单独设限' : formatCompactNumber(budget.embeddingTotalTokens)}</strong></span>
          <span>已分配 <strong>{formatCompactNumber(embeddingAllocated)}</strong></span>
          <span>待分配 <strong>{budget.embeddingUnallocatedTokens == null ? '—' : formatCompactNumber(budget.embeddingUnallocatedTokens)}</strong></span>
        </div>
        <progress className="admin-budget-progress" max={100} value={embeddingPercent} aria-label={`向量已分配比例 ${embeddingPercent}%`} />
        <form
          className="admin-inline-form"
          onSubmit={(event) => {
            event.preventDefault()
            if (!embeddingInvalid && budget.totalTokens != null) embeddingMutation.mutate()
          }}
        >
          <input
            aria-label="团队向量模型 Token 总额"
            inputMode="numeric"
            placeholder="留空不单独限制；例如输入 1000000"
            value={embeddingValue}
            onChange={(event) => setEmbeddingTotalInput(event.target.value)}
          />
          <button
            className="button button-secondary"
            type="submit"
            disabled={budget.totalTokens == null || embeddingInvalid || embeddingMutation.isPending}
          >
            {embeddingMutation.isPending ? '保存中…' : '保存向量总额'}
          </button>
        </form>
        {embeddingMutation.isError ? <p className="admin-form-error">{embeddingMutation.error.message}</p> : null}
        {embeddingMutation.isSuccess ? <p className="admin-form-success">团队向量模型 Token 总额已更新。</p> : null}
      </div>
    </div>
  )
}

function Metric({ icon: Icon, label, value, note }: { icon: typeof UsersThree; label: string; value?: number | string; note: string }) {
  return <section className="surface admin-metric"><span><Icon size={19} /></span><div><small>{label}</small><strong>{value ?? '—'}</strong><p>{note}</p></div></section>
}
