import {
  Buildings,
  Check,
  Copy,
  Crown,
  Key,
  MagnifyingGlass,
  PencilSimple,
  Plus,
  Prohibit,
  ShieldCheck,
  Sparkle,
  Trash,
  UsersThree,
  X,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useState } from 'react'
import {
  createPlatformPlan,
  deletePlatformPlan,
  generatePlatformLicenseCodes,
  getPlatformLicenseCodes,
  getPlatformOverview,
  getPlatformPlans,
  getPlatformTenants,
  revokePlatformLicenseCode,
  updatePlatformPlan,
  updatePlatformTenantSubscription,
  type LicenseCodeItem,
  type PlatformPlan,
  type PlatformPlanInput,
  type PlatformTenant,
} from '../api/platform-api'
import { useAuth } from '../auth/use-auth'
import { formatCompactNumber } from '../components/assistant/assistant-session'
import { SelectField } from '../components/forms/SelectField'

const FALLBACK_PLAN_OPTIONS = [
  { value: 'SVIP', label: '企业 SVIP（SVIP）' },
  { value: 'PRO', label: '专业版（PRO）' },
  { value: 'STARTER', label: '标准版（STARTER）' },
]

function formatDateTime(value: string | null) {
  if (!value) return '永久有效'
  return new Date(value).toLocaleDateString('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit' })
}

function formatPrice(value: number | string) {
  const num = Number(value)
  if (!Number.isFinite(num) || num <= 0) return '免费'
  return `¥${num.toLocaleString('zh-CN', { minimumFractionDigits: 0, maximumFractionDigits: 2 })}`
}

export function PlatformAdminPage() {
  const session = useAuth()
  const queryClient = useQueryClient()
  const [tab, setTab] = useState<'TENANTS' | 'PLANS' | 'CODES'>('TENANTS')
  const [tenantKeyword, setTenantKeyword] = useState('')
  const [tenantPlanFilter, setTenantPlanFilter] = useState('')
  const [tenantStatusFilter, setTenantStatusFilter] = useState('')
  const [codeStatusFilter, setCodeStatusFilter] = useState('')
  const [codeKeyword, setCodeKeyword] = useState('')
  const [editingTenant, setEditingTenant] = useState<PlatformTenant | null>(null)
  const [editingPlan, setEditingPlan] = useState<PlatformPlan | 'new' | null>(null)
  const [generatedCodes, setGeneratedCodes] = useState<LicenseCodeItem[]>([])
  const [copiedCode, setCopiedCode] = useState('')
  const [notice, setNotice] = useState('')

  const overviewQuery = useQuery({
    queryKey: ['platform-overview'],
    queryFn: getPlatformOverview,
    enabled: Boolean(session.platformAdmin),
  })

  const plansQuery = useQuery({
    queryKey: ['platform-plans'],
    queryFn: getPlatformPlans,
    enabled: Boolean(session.platformAdmin),
  })

  const tenantsQuery = useQuery({
    queryKey: ['platform-tenants', tenantKeyword, tenantPlanFilter, tenantStatusFilter],
    queryFn: () => getPlatformTenants({
      keyword: tenantKeyword,
      planCode: tenantPlanFilter,
      status: tenantStatusFilter,
      page: 0,
      size: 50,
    }),
    enabled: Boolean(session.platformAdmin) && tab === 'TENANTS',
  })

  const codesQuery = useQuery({
    queryKey: ['platform-license-codes', codeStatusFilter, codeKeyword],
    queryFn: () => getPlatformLicenseCodes({
      status: codeStatusFilter,
      keyword: codeKeyword,
      page: 0,
      size: 50,
    }),
    enabled: Boolean(session.platformAdmin) && tab === 'CODES',
  })

  const revokeMutation = useMutation({
    mutationFn: revokePlatformLicenseCode,
    onSuccess: async () => {
      setNotice('激活码已作废')
      await queryClient.invalidateQueries({ queryKey: ['platform-license-codes'] })
      await queryClient.invalidateQueries({ queryKey: ['platform-overview'] })
    },
    onError: (err) => setNotice(err instanceof Error ? err.message : '操作失败'),
  })

  const deletePlanMutation = useMutation({
    mutationFn: deletePlatformPlan,
    onSuccess: async () => {
      setNotice('套餐已删除')
      await queryClient.invalidateQueries({ queryKey: ['platform-plans'] })
    },
    onError: (err) => setNotice(err instanceof Error ? err.message : '删除套餐失败'),
  })

  async function handleCopy(text: string) {
    try {
      await navigator.clipboard.writeText(text)
      setCopiedCode(text)
      window.setTimeout(() => setCopiedCode((prev) => (prev === text ? '' : prev)), 2000)
    } catch {
      setNotice('浏览器不支持剪贴板复制，请手动复制')
    }
  }

  if (!session.platformAdmin) {
    return (
      <section className="module-page admin-page">
        <div className="surface platform-card" style={{ maxWidth: 540 }}>
          <h2>需要平台超级管理员权限</h2>
          <p style={{ color: '#64748b', marginTop: 8 }}>
            请在服务端配置 <code>PLATFORM_SUPER_ADMIN_EMAILS</code> 或在数据库中为当前账号开启 <code>is_platform_admin</code>。
          </p>
        </div>
      </section>
    )
  }

  const ov = overviewQuery.data
  const plans = plansQuery.data ?? []
  const tenants = tenantsQuery.data?.content ?? []
  const codes = codesQuery.data?.content ?? []

  const planFilterOptions = [
    { value: '', label: '全部套餐' },
    ...(plans.length > 0
      ? plans.map((p) => ({ value: p.code, label: `${p.name}（${p.code}）` }))
      : FALLBACK_PLAN_OPTIONS),
  ]

  return (
    <section className="module-page admin-page">
      <header className="page-heading module-heading">
        <div>
          <p className="eyebrow">SaaS 运营中心</p>
          <h1>平台运营后台</h1>
          <p>统一管理全平台套餐目录、功能权限、租户订阅、有效期与卡密兑换码，支持人工开通、续期与停用管控。</p>
        </div>
      </header>

      {notice ? (
        <div className="crm-inline-notice" role="status">
          <span>{notice}</span>
          <button type="button" onClick={() => setNotice('')}>关闭</button>
        </div>
      ) : null}

      {overviewQuery.isError ? (
        <p className="admin-form-error" role="alert">
          读取平台概览失败：{overviewQuery.error instanceof Error ? overviewQuery.error.message : '请检查后端服务状态'}
        </p>
      ) : null}

      <section className="admin-metric-grid platform-metric-grid">
        <section className="surface admin-metric">
          <span><Buildings size={19} /></span>
          <div>
            <small>总租户数</small>
            <strong>{ov?.totalTenants ?? '—'}</strong>
            <p>活跃用户 {ov?.totalUsers ?? '—'} 人</p>
          </div>
        </section>
        <section className="surface admin-metric">
          <span><ShieldCheck size={19} /></span>
          <div>
            <small>有效旗舰/SVIP 租户</small>
            <strong>{ov?.activeSvipTenants ?? '—'}</strong>
            <p>7日内到期 {ov?.expiringSoonTenants ?? 0} 家 · 已停用 {ov?.suspendedTenants ?? 0} 家</p>
          </div>
        </section>
        <section className="surface admin-metric">
          <span><Sparkle size={19} /></span>
          <div>
            <small>近 30 天 AI 消耗</small>
            <strong>{ov ? formatCompactNumber(ov.totalAiTokens30d) : '—'}</strong>
            <p>累计调用 {ov?.totalAiCalls30d ?? 0} 次</p>
          </div>
        </section>
        <section className="surface admin-metric">
          <span><Key size={19} /></span>
          <div>
            <small>可用激活码</small>
            <strong>{ov?.activeLicenseCodes ?? '—'}</strong>
            <p>可供付费客户自助兑换</p>
          </div>
        </section>
      </section>

      <div className="knowledge-tabs" role="tablist" aria-label="平台运营视图">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'TENANTS'}
          onClick={() => setTab('TENANTS')}
        >
          <Buildings size={16} />
          租户与套餐管理
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'PLANS'}
          onClick={() => setTab('PLANS')}
        >
          <Crown size={16} />
          套餐管理
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'CODES'}
          onClick={() => setTab('CODES')}
        >
          <Key size={16} />
          套餐激活码（卡密）
        </button>
      </div>

      {tab === 'TENANTS' ? (
        <section className="surface platform-card">
          <div className="module-toolbar">
            <div>
              <h2>全部租户</h2>
              <span>共 {tenantsQuery.data?.totalElements ?? 0} 家团队</span>
            </div>
            <div className="toolbar-controls">
              <label className="compact-search">
                <MagnifyingGlass size={15} />
                <input
                  aria-label="搜索租户"
                  placeholder="搜索团队名称或标识"
                  value={tenantKeyword}
                  onChange={(e) => setTenantKeyword(e.target.value)}
                />
              </label>
              <SelectField
                className="is-compact"
                ariaLabel="按套餐筛选"
                value={tenantPlanFilter}
                onChange={setTenantPlanFilter}
                options={planFilterOptions}
              />
              <SelectField
                className="is-compact"
                ariaLabel="按状态筛选"
                value={tenantStatusFilter}
                onChange={setTenantStatusFilter}
                options={[
                  { value: '', label: '全部状态' },
                  { value: 'ACTIVE', label: '正常' },
                  { value: 'SUSPENDED', label: '已停用' },
                ]}
              />
            </div>
          </div>

          {tenantsQuery.isPending ? (
            <div className="audit-state">正在读取租户列表…</div>
          ) : tenantsQuery.isError ? (
            <div className="audit-state is-error">
              读取租户列表失败：{tenantsQuery.error instanceof Error ? tenantsQuery.error.message : '请稍后重试'}
            </div>
          ) : tenants.length === 0 ? (
            <div className="audit-state">暂无匹配的租户</div>
          ) : (
            <div className="workspace-table-wrap">
              <table className="workspace-table">
                <thead>
                  <tr>
                    <th>团队名称</th>
                    <th>套餐</th>
                    <th>有效期</th>
                    <th>成员 / 上限</th>
                    <th>近 30 天 AI 消耗</th>
                    <th>状态</th>
                    <th>操作</th>
                  </tr>
                </thead>
                <tbody>
                  {tenants.map((tenant) => (
                    <tr key={tenant.id}>
                      <td>
                        <strong>{tenant.name}</strong>
                        <div className="platform-subtext">{tenant.slug}</div>
                      </td>
                      <td><span className="admin-plan-pill">{tenant.planCode}</span></td>
                      <td>{formatDateTime(tenant.planExpiresAt)}</td>
                      <td>
                        <span className="platform-inline-meta">
                          <UsersThree size={14} />
                          {tenant.activeMembers} / {tenant.maxMembers}
                        </span>
                      </td>
                      <td>{formatCompactNumber(tenant.aiTokens30d)}（{tenant.aiCalls30d} 次）</td>
                      <td>
                        <span className={`platform-status-pill${tenant.status === 'ACTIVE' ? ' is-active' : ' is-suspended'}`}>
                          {tenant.status === 'ACTIVE' ? '正常' : '已停用'}
                        </span>
                      </td>
                      <td>
                        <button
                          type="button"
                          className="button button-secondary compact-button"
                          onClick={() => setEditingTenant(tenant)}
                        >
                          调整套餐 / 续期
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
      ) : tab === 'PLANS' ? (
        <section className="surface platform-card">
          <div className="module-toolbar">
            <div>
              <h2>平台套餐目录</h2>
              <span>共 {plans.length} 套方案 · 修改权限开关后即时生效于 Agent 工作台与智能客服</span>
            </div>
            <div className="toolbar-controls">
              <button
                type="button"
                className="button button-primary compact-button"
                onClick={() => setEditingPlan('new')}
              >
                <Plus size={15} /> 新增套餐
              </button>
            </div>
          </div>

          {plansQuery.isPending ? (
            <div className="audit-state">正在读取套餐配置…</div>
          ) : plansQuery.isError ? (
            <div className="audit-state is-error">
              读取套餐配置失败：{plansQuery.error instanceof Error ? plansQuery.error.message : '请稍后重试'}
            </div>
          ) : plans.length === 0 ? (
            <div className="audit-state">暂无套餐方案</div>
          ) : (
            <div className="workspace-table-wrap">
              <table className="workspace-table">
                <thead>
                  <tr>
                    <th>套餐名称 / 标识</th>
                    <th>参考定价</th>
                    <th>默认配额</th>
                    <th>功能权限</th>
                    <th>在用租户</th>
                    <th>状态</th>
                    <th>操作</th>
                  </tr>
                </thead>
                <tbody>
                  {plans.map((plan) => (
                    <tr key={plan.code}>
                      <td>
                        <div className="platform-plan-title">
                          <strong>{plan.name}</strong>
                          <span className="admin-plan-pill">{plan.code}</span>
                          {plan.builtIn ? <span className="platform-builtin-tag">系统内置</span> : null}
                        </div>
                        {plan.description ? <div className="platform-subtext">{plan.description}</div> : null}
                      </td>
                      <td>
                        <div>月：{formatPrice(plan.monthlyPrice)}</div>
                        <div className="platform-subtext">年：{formatPrice(plan.yearlyPrice)}</div>
                      </td>
                      <td>
                        <div>{plan.defaultDurationDays} 天 · {plan.defaultMaxMembers} 席位</div>
                        <div className="platform-subtext">
                          建议 Token：{plan.defaultAiTokenBudget > 0 ? formatCompactNumber(plan.defaultAiTokenBudget) : '不限'}
                        </div>
                      </td>
                      <td>
                        <div className="platform-plan-badges">
                          {plan.agentModeEnabled ? <span className="platform-feature-pill is-on">自主 Agent</span> : null}
                          {plan.customerServiceEnabled ? <span className="platform-feature-pill is-on">智能客服</span> : null}
                          {!plan.agentModeEnabled && !plan.customerServiceEnabled ? (
                            <span className="platform-feature-pill">基础 CRM</span>
                          ) : null}
                        </div>
                      </td>
                      <td>{plan.tenantCount} 家</td>
                      <td>
                        <span className={`platform-status-pill${plan.active ? ' is-active' : ' is-revoked'}`}>
                          {plan.active ? '已上架' : '已停用'}
                        </span>
                      </td>
                      <td>
                        <div className="platform-row-actions">
                          <button
                            type="button"
                            className="button button-secondary compact-button"
                            onClick={() => setEditingPlan(plan)}
                          >
                            <PencilSimple size={14} /> 编辑
                          </button>
                          {!plan.builtIn ? (
                            <button
                              type="button"
                              className="button button-secondary compact-button"
                              disabled={deletePlanMutation.isPending || plan.tenantCount > 0}
                              title={plan.tenantCount > 0 ? '仍有租户使用该套餐，请改用停用' : '删除自定义套餐'}
                              onClick={() => {
                                if (window.confirm(`确定删除套餐「${plan.name}（${plan.code}）」吗？`)) {
                                  deletePlanMutation.mutate(plan.code)
                                }
                              }}
                            >
                              <Trash size={14} /> 删除
                            </button>
                          ) : null}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
      ) : (
        <div className="platform-stack">
          <GenerateCodesForm
            plans={plans}
            onGenerated={async (items) => {
              setGeneratedCodes(items)
              setNotice(`已生成 ${items.length} 个套餐激活码`)
              await queryClient.invalidateQueries({ queryKey: ['platform-license-codes'] })
              await queryClient.invalidateQueries({ queryKey: ['platform-overview'] })
            }}
          />

          {generatedCodes.length > 0 ? (
            <section className="surface platform-card">
              <div className="panel-header">
                <div>
                  <h3>本次新生成的激活码</h3>
                  <p>发给付费客户后，客户在「团队管理 → 套餐激活码兑换」粘贴即可自动开通或续期。</p>
                </div>
                <button
                  type="button"
                  className="button button-secondary compact-button"
                  onClick={() => void handleCopy(generatedCodes.map((c) => c.code).join('\n'))}
                >
                  <Copy size={14} /> 复制全部
                </button>
              </div>
              <div className="platform-code-chips">
                {generatedCodes.map((item) => (
                  <button
                    key={item.id}
                    type="button"
                    className="button button-secondary compact-button platform-code-chip"
                    onClick={() => void handleCopy(item.code)}
                  >
                    <code>{item.code}</code>
                    {copiedCode === item.code ? <Check size={14} /> : <Copy size={14} />}
                  </button>
                ))}
              </div>
            </section>
          ) : null}

          <section className="surface platform-card">
            <div className="module-toolbar">
              <div>
                <h2>激活码记录</h2>
                <span>共 {codesQuery.data?.totalElements ?? 0} 条</span>
              </div>
              <div className="toolbar-controls">
                <label className="compact-search">
                  <MagnifyingGlass size={15} />
                  <input
                    aria-label="搜索激活码"
                    placeholder="搜索卡密、备注或已兑换团队"
                    value={codeKeyword}
                    onChange={(e) => setCodeKeyword(e.target.value)}
                  />
                </label>
                <SelectField
                  className="is-compact"
                  ariaLabel="按激活码状态筛选"
                  value={codeStatusFilter}
                  onChange={setCodeStatusFilter}
                  options={[
                    { value: '', label: '全部状态' },
                    { value: 'ACTIVE', label: '可用' },
                    { value: 'REDEEMED', label: '已兑换' },
                    { value: 'REVOKED', label: '已作废' },
                  ]}
                />
              </div>
            </div>

            {codesQuery.isPending ? (
              <div className="audit-state">正在读取激活码列表…</div>
            ) : codesQuery.isError ? (
              <div className="audit-state is-error">
                读取激活码失败：{codesQuery.error instanceof Error ? codesQuery.error.message : '请稍后重试'}
              </div>
            ) : codes.length === 0 ? (
              <div className="audit-state">暂无激活码记录</div>
            ) : (
              <div className="workspace-table-wrap">
                <table className="workspace-table">
                  <thead>
                    <tr>
                      <th>激活码</th>
                      <th>套餐 / 天数</th>
                      <th>席位上限</th>
                      <th>状态</th>
                      <th>兑换归属</th>
                      <th>备注</th>
                      <th>操作</th>
                    </tr>
                  </thead>
                  <tbody>
                    {codes.map((item) => (
                      <tr key={item.id}>
                        <td><code className="platform-code-text">{item.code}</code></td>
                        <td><span className="admin-plan-pill">{item.planCode}</span> · {item.durationDays} 天</td>
                        <td>{item.maxMembers} 人</td>
                        <td>
                          <span className={`platform-status-pill is-${item.status.toLowerCase()}`}>
                            {item.status === 'ACTIVE' ? '可用' : item.status === 'REDEEMED' ? '已兑换' : '已作废'}
                          </span>
                        </td>
                        <td>
                          {item.redeemedOrganizationName
                            ? `${item.redeemedOrganizationName}（${item.redeemedByEmail ?? ''}）`
                            : '—'}
                        </td>
                        <td>{item.note || '—'}</td>
                        <td>
                          {item.status === 'ACTIVE' ? (
                            <div className="platform-row-actions">
                              <button
                                type="button"
                                className="button button-secondary compact-button"
                                onClick={() => void handleCopy(item.code)}
                              >
                                {copiedCode === item.code ? '已复制' : '复制'}
                              </button>
                              <button
                                type="button"
                                className="button button-secondary compact-button"
                                disabled={revokeMutation.isPending}
                                onClick={() => revokeMutation.mutate(item.id)}
                              >
                                <Prohibit size={14} /> 作废
                              </button>
                            </div>
                          ) : '—'}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>
        </div>
      )}

      {editingTenant ? (
        <EditTenantModal
          tenant={editingTenant}
          plans={plans}
          onClose={() => setEditingTenant(null)}
          onSaved={async () => {
            setEditingTenant(null)
            setNotice(`已更新租户「${editingTenant.name}」的套餐与状态`)
            await queryClient.invalidateQueries({ queryKey: ['platform-tenants'] })
            await queryClient.invalidateQueries({ queryKey: ['platform-overview'] })
            await queryClient.invalidateQueries({ queryKey: ['platform-plans'] })
          }}
        />
      ) : null}

      {editingPlan ? (
        <PlanEditorModal
          key={editingPlan === 'new' ? 'new-plan' : editingPlan.code}
          plan={editingPlan === 'new' ? null : editingPlan}
          onClose={() => setEditingPlan(null)}
          onSaved={async (saved) => {
            setEditingPlan(null)
            setNotice(`已保存套餐「${saved.name}（${saved.code}）」`)
            await queryClient.invalidateQueries({ queryKey: ['platform-plans'] })
            await queryClient.invalidateQueries({ queryKey: ['platform-overview'] })
          }}
        />
      ) : null}
    </section>
  )
}

function GenerateCodesForm({
  plans,
  onGenerated,
}: {
  plans: PlatformPlan[]
  onGenerated: (items: LicenseCodeItem[]) => Promise<void>
}) {
  const activePlans = plans.filter((p) => p.active)
  const planOptions = activePlans.length > 0
    ? activePlans.map((p) => ({ value: p.code, label: `${p.name}（${p.code}）` }))
    : FALLBACK_PLAN_OPTIONS

  const [planCode, setPlanCode] = useState('SVIP')
  const [durationDays, setDurationDays] = useState('365')
  const [maxMembers, setMaxMembers] = useState('50')
  const [count, setCount] = useState('1')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')

  const mutation = useMutation({
    mutationFn: () => generatePlatformLicenseCodes({
      planCode,
      durationDays: Number(durationDays) || 365,
      maxMembers: Number(maxMembers) || 50,
      count: Number(count) || 1,
      note: note.trim() || undefined,
    }),
    onSuccess: async (items) => {
      setError('')
      setNote('')
      await onGenerated(items)
    },
    onError: (err) => setError(err instanceof Error ? err.message : '生成失败'),
  })

  function handlePlanChange(nextCode: string) {
    setPlanCode(nextCode)
    const matched = plans.find((p) => p.code === nextCode)
    if (matched) {
      setDurationDays(String(matched.defaultDurationDays))
      setMaxMembers(String(matched.defaultMaxMembers))
    }
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    mutation.mutate()
  }

  return (
    <section className="surface platform-card">
      <div className="panel-header">
        <div>
          <h2>生成套餐激活码</h2>
          <p>适合线下微信/支付宝/对公转账成交后，直接发放卡密给客户自助激活或续期。</p>
        </div>
        <span className="drawer-title-icon"><Key size={18} /></span>
      </div>
      <form className="admin-team-form platform-generate-form" onSubmit={handleSubmit}>
        <div className="platform-form-grid">
          <div className="admin-form-field">
            <span>目标套餐</span>
            <SelectField
              ariaLabel="激活码套餐"
              value={planCode}
              onChange={handlePlanChange}
              options={planOptions}
            />
          </div>
          <label>
            <span>有效天数</span>
            <input type="number" min={1} max={3650} value={durationDays} onChange={(e) => setDurationDays(e.target.value)} required />
          </label>
          <label>
            <span>席位上限</span>
            <input type="number" min={1} max={10000} value={maxMembers} onChange={(e) => setMaxMembers(e.target.value)} required />
          </label>
          <label>
            <span>生成数量（1~50）</span>
            <input type="number" min={1} max={50} value={count} onChange={(e) => setCount(e.target.value)} required />
          </label>
          <label className="platform-form-note">
            <span>备注（客户名 / 订单号）</span>
            <input type="text" maxLength={255} placeholder="如：星辰新能源年费" value={note} onChange={(e) => setNote(e.target.value)} />
          </label>
        </div>
        {error ? <p className="admin-form-error">{error}</p> : null}
        <div className="settings-form-actions">
          <span className="model-test-result">选择套餐时自动带入默认天数与席位上限，支持并发核销防双花。</span>
          <button type="submit" className="button button-primary" disabled={mutation.isPending}>
            <Plus size={15} /> {mutation.isPending ? '生成中…' : '立即生成激活码'}
          </button>
        </div>
      </form>
    </section>
  )
}

function PlanEditorModal({
  plan,
  onClose,
  onSaved,
}: {
  plan: PlatformPlan | null
  onClose: () => void
  onSaved: (saved: PlatformPlan) => Promise<void>
}) {
  const isNew = !plan
  const [code, setCode] = useState(plan?.code ?? '')
  const [name, setName] = useState(plan?.name ?? '')
  const [description, setDescription] = useState(plan?.description ?? '')
  const [monthlyPrice, setMonthlyPrice] = useState(String(plan?.monthlyPrice ?? 0))
  const [yearlyPrice, setYearlyPrice] = useState(String(plan?.yearlyPrice ?? 0))
  const [defaultDurationDays, setDefaultDurationDays] = useState(String(plan?.defaultDurationDays ?? 365))
  const [defaultMaxMembers, setDefaultMaxMembers] = useState(String(plan?.defaultMaxMembers ?? 50))
  const [defaultAiTokenBudget, setDefaultAiTokenBudget] = useState(String(plan?.defaultAiTokenBudget ?? 0))
  const [sortOrder, setSortOrder] = useState(String(plan?.sortOrder ?? 100))
  const [agentModeEnabled, setAgentModeEnabled] = useState(plan?.agentModeEnabled ?? false)
  const [customerServiceEnabled, setCustomerServiceEnabled] = useState(plan?.customerServiceEnabled ?? false)
  const [active, setActive] = useState(plan?.active ?? true)
  const [error, setError] = useState('')

  const mutation = useMutation({
    mutationFn: () => {
      const payload: PlatformPlanInput = {
        code: isNew ? code.trim().toUpperCase() : plan.code,
        name: name.trim(),
        description: description.trim(),
        monthlyPrice: Math.max(0, Number(monthlyPrice) || 0),
        yearlyPrice: Math.max(0, Number(yearlyPrice) || 0),
        defaultDurationDays: Math.max(1, Number(defaultDurationDays) || 365),
        defaultMaxMembers: Math.max(1, Number(defaultMaxMembers) || 50),
        defaultAiTokenBudget: Math.max(0, Number(defaultAiTokenBudget) || 0),
        agentModeEnabled,
        customerServiceEnabled,
        sortOrder: Math.max(0, Number(sortOrder) || 0),
        active,
      }
      return isNew ? createPlatformPlan(payload) : updatePlatformPlan(plan.code, payload)
    },
    onSuccess: async (saved) => {
      setError('')
      await onSaved(saved)
    },
    onError: (err) => setError(err instanceof Error ? err.message : '保存套餐失败'),
  })

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    mutation.mutate()
  }

  return (
    <div className="admin-modal-backdrop" role="presentation" onClick={onClose}>
      <section
        className="admin-modal platform-plan-modal"
        role="dialog"
        aria-modal="true"
        aria-label={isNew ? '新增平台套餐' : `编辑套餐 ${plan.name}`}
        onClick={(event) => event.stopPropagation()}
      >
        <header>
          <span className="drawer-title-icon"><Crown size={20} /></span>
          <div>
            <h2>{isNew ? '新增平台套餐' : `编辑套餐：${plan.name}`}</h2>
            <p>{isNew ? '定义新的 SaaS 订阅方案、参考定价、默认配额与权限开关。' : `套餐标识 ${plan.code} · 当前 ${plan.tenantCount} 家租户在用`}</p>
          </div>
          <button type="button" className="icon-button" aria-label="关闭" onClick={onClose}><X size={18} /></button>
        </header>
        <form onSubmit={handleSubmit}>
          <div className="platform-plan-form-grid">
            <label>
              <span>套餐标识（英文大写）</span>
              <input
                required
                disabled={!isNew}
                maxLength={32}
                pattern="[A-Za-z][A-Za-z0-9_-]{1,31}"
                title="以字母开头，2~32位字母、数字、下划线或连字符"
                placeholder="例如：ENTERPRISE / TRIAL"
                value={code}
                onChange={(e) => setCode(e.target.value.toUpperCase())}
              />
            </label>
            <label>
              <span>套餐名称</span>
              <input required maxLength={100} placeholder="例如：企业旗舰版" value={name} onChange={(e) => setName(e.target.value)} />
            </label>
            <label>
              <span>参考月价（元）</span>
              <input required type="number" min={0} step="0.01" value={monthlyPrice} onChange={(e) => setMonthlyPrice(e.target.value)} />
            </label>
            <label>
              <span>参考年价（元）</span>
              <input required type="number" min={0} step="0.01" value={yearlyPrice} onChange={(e) => setYearlyPrice(e.target.value)} />
            </label>
            <label>
              <span>默认发卡天数</span>
              <input required type="number" min={1} max={3650} value={defaultDurationDays} onChange={(e) => setDefaultDurationDays(e.target.value)} />
            </label>
            <label>
              <span>默认成员席位上限</span>
              <input required type="number" min={1} max={10000} value={defaultMaxMembers} onChange={(e) => setDefaultMaxMembers(e.target.value)} />
            </label>
            <label>
              <span>建议月度 AI Token 额度（0 为不限）</span>
              <input required type="number" min={0} step={1000} value={defaultAiTokenBudget} onChange={(e) => setDefaultAiTokenBudget(e.target.value)} />
            </label>
            <label>
              <span>排序权重（越小越靠前）</span>
              <input required type="number" min={0} max={9999} value={sortOrder} onChange={(e) => setSortOrder(e.target.value)} />
            </label>
          </div>

          <div className="platform-plan-checks">
            <label className="admin-team-switch-check">
              <input type="checkbox" checked={agentModeEnabled} onChange={(e) => setAgentModeEnabled(e.target.checked)} />
              <span>开放自主 Agent 模式</span>
            </label>
            <label className="admin-team-switch-check">
              <input type="checkbox" checked={customerServiceEnabled} onChange={(e) => setCustomerServiceEnabled(e.target.checked)} />
              <span>开放智能客服（Telegram / 飞书）</span>
            </label>
            <label className="admin-team-switch-check">
              <input
                type="checkbox"
                disabled={plan?.code === 'STARTER'}
                checked={active}
                onChange={(e) => setActive(e.target.checked)}
              />
              <span>上架启用{plan?.code === 'STARTER' ? '（基础保底套餐不可停用）' : ''}</span>
            </label>
          </div>

          <label>
            <span>套餐说明</span>
            <textarea
              className="platform-plan-textarea"
              maxLength={500}
              rows={3}
              placeholder="简述该套餐适用客户规模与核心权益"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
            />
          </label>

          {error ? <p className="admin-form-error">{error}</p> : null}
          <footer>
            <button type="button" className="button button-secondary" onClick={onClose}>取消</button>
            <button type="submit" className="button button-primary" disabled={mutation.isPending}>
              {mutation.isPending ? '保存中…' : '保存套餐'}
            </button>
          </footer>
        </form>
      </section>
    </div>
  )
}

function EditTenantModal({
  tenant,
  plans,
  onClose,
  onSaved,
}: {
  tenant: PlatformTenant
  plans: PlatformPlan[]
  onClose: () => void
  onSaved: () => Promise<void>
}) {
  const [planCode, setPlanCode] = useState(tenant.planCode || 'STARTER')
  const [status, setStatus] = useState<'ACTIVE' | 'SUSPENDED'>(tenant.status === 'SUSPENDED' ? 'SUSPENDED' : 'ACTIVE')
  const [maxMembers, setMaxMembers] = useState(String(tenant.maxMembers || 50))
  const [extendDays, setExtendDays] = useState('')
  const [permanent, setPermanent] = useState(false)
  const [error, setError] = useState('')

  const planOptions = plans.length > 0
    ? plans
        .filter((p) => p.active || p.code === tenant.planCode)
        .map((p) => ({ value: p.code, label: `${p.name}（${p.code}）${p.active ? '' : ' · 已停用'}` }))
    : FALLBACK_PLAN_OPTIONS
  if (planCode && !planOptions.some((o) => o.value === planCode)) {
    planOptions.push({ value: planCode, label: `${planCode}（历史套餐）` })
  }

  const mutation = useMutation({
    mutationFn: () => updatePlatformTenantSubscription(tenant.id, {
      planCode,
      status,
      maxMembers: Number(maxMembers) || 50,
      extendDays: !permanent && Number(extendDays) > 0 ? Number(extendDays) : undefined,
      permanent: permanent || undefined,
    }),
    onSuccess: async () => {
      setError('')
      await onSaved()
    },
    onError: (err) => setError(err instanceof Error ? err.message : '保存失败'),
  })

  function handlePlanChange(nextCode: string) {
    setPlanCode(nextCode)
    const matched = plans.find((p) => p.code === nextCode)
    if (matched) {
      setMaxMembers(String(matched.defaultMaxMembers))
    }
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    mutation.mutate()
  }

  return (
    <div className="admin-modal-backdrop" role="presentation" onClick={onClose}>
      <section
        className="admin-modal"
        role="dialog"
        aria-modal="true"
        aria-label="调整租户套餐"
        onClick={(event) => event.stopPropagation()}
      >
        <header>
          <span className="drawer-title-icon"><Buildings size={20} /></span>
          <div>
            <h2>调整租户：{tenant.name}</h2>
            <p>当前到期时间：{formatDateTime(tenant.planExpiresAt)}</p>
          </div>
          <button type="button" className="icon-button" aria-label="关闭" onClick={onClose}><X size={18} /></button>
        </header>
        <form onSubmit={handleSubmit}>
          <div className="admin-form-field">
            <span>套餐版本</span>
            <SelectField
              ariaLabel="租户套餐版本"
              value={planCode}
              onChange={handlePlanChange}
              options={planOptions}
            />
          </div>
          <label>
            <span>顺延天数（留空则保持原到期日）</span>
            <input
              type="number"
              min={1}
              max={3650}
              disabled={permanent}
              placeholder="例如 30 / 90 / 365"
              value={extendDays}
              onChange={(e) => setExtendDays(e.target.value)}
            />
          </label>
          <label className="admin-team-switch-check">
            <input type="checkbox" checked={permanent} onChange={(e) => setPermanent(e.target.checked)} />
            <span>设为永久有效（清空到期日）</span>
          </label>
          <label>
            <span>成员席位上限</span>
            <input type="number" min={1} max={10000} value={maxMembers} onChange={(e) => setMaxMembers(e.target.value)} required />
          </label>
          <div className="admin-form-field">
            <span>租户状态</span>
            <SelectField
              ariaLabel="租户状态"
              value={status}
              onChange={(v) => setStatus(v as 'ACTIVE' | 'SUSPENDED')}
              options={[
                { value: 'ACTIVE', label: '正常（ACTIVE）' },
                { value: 'SUSPENDED', label: '停用（SUSPENDED）' },
              ]}
            />
          </div>
          {error ? <p className="admin-form-error">{error}</p> : null}
          <footer>
            <button type="button" className="button button-secondary" onClick={onClose}>取消</button>
            <button type="submit" className="button button-primary" disabled={mutation.isPending}>
              {mutation.isPending ? '保存中…' : '保存变更'}
            </button>
          </footer>
        </form>
      </section>
    </div>
  )
}
