import {
  Buildings,
  Check,
  Copy,
  Key,
  MagnifyingGlass,
  Plus,
  Prohibit,
  ShieldCheck,
  Sparkle,
  UsersThree,
  X,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useState } from 'react'
import {
  generatePlatformLicenseCodes,
  getPlatformLicenseCodes,
  getPlatformOverview,
  getPlatformTenants,
  revokePlatformLicenseCode,
  updatePlatformTenantSubscription,
  type LicenseCodeItem,
  type PlatformTenant,
} from '../api/platform-api'
import { useAuth } from '../auth/use-auth'
import { formatCompactNumber } from '../components/assistant/assistant-session'
import { SelectField } from '../components/forms/SelectField'

function formatDateTime(value: string | null) {
  if (!value) return '永久有效'
  return new Date(value).toLocaleDateString('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit' })
}

export function PlatformAdminPage() {
  const session = useAuth()
  const queryClient = useQueryClient()
  const [tab, setTab] = useState<'TENANTS' | 'CODES'>('TENANTS')
  const [tenantKeyword, setTenantKeyword] = useState('')
  const [tenantPlanFilter, setTenantPlanFilter] = useState('')
  const [tenantStatusFilter, setTenantStatusFilter] = useState('')
  const [codeStatusFilter, setCodeStatusFilter] = useState('')
  const [codeKeyword, setCodeKeyword] = useState('')
  const [editingTenant, setEditingTenant] = useState<PlatformTenant | null>(null)
  const [generatedCodes, setGeneratedCodes] = useState<LicenseCodeItem[]>([])
  const [copiedCode, setCopiedCode] = useState('')
  const [notice, setNotice] = useState('')

  const overviewQuery = useQuery({
    queryKey: ['platform-overview'],
    queryFn: getPlatformOverview,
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
  const tenants = tenantsQuery.data?.content ?? []
  const codes = codesQuery.data?.content ?? []

  return (
    <section className="module-page admin-page">
      <header className="page-heading module-heading">
        <div>
          <p className="eyebrow">SaaS 运营中心</p>
          <h1>平台运营后台</h1>
          <p>统一管理全平台租户套餐、有效期、席位上限与卡密兑换码，支持人工开通、续期与停用管控。</p>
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
            <small>有效 SVIP 租户</small>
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
                options={[
                  { value: '', label: '全部套餐' },
                  { value: 'SVIP', label: 'SVIP' },
                  { value: 'PRO', label: 'PRO' },
                  { value: 'STARTER', label: 'STARTER' },
                ]}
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
      ) : (
        <div className="platform-stack">
          <GenerateCodesForm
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
          onClose={() => setEditingTenant(null)}
          onSaved={async () => {
            setEditingTenant(null)
            setNotice(`已更新租户「${editingTenant.name}」的套餐与状态`)
            await queryClient.invalidateQueries({ queryKey: ['platform-tenants'] })
            await queryClient.invalidateQueries({ queryKey: ['platform-overview'] })
          }}
        />
      ) : null}
    </section>
  )
}

function GenerateCodesForm({ onGenerated }: { onGenerated: (items: LicenseCodeItem[]) => Promise<void> }) {
  const [planCode, setPlanCode] = useState<'SVIP' | 'PRO' | 'STARTER'>('SVIP')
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
              onChange={(v) => setPlanCode(v as 'SVIP' | 'PRO' | 'STARTER')}
              options={[
                { value: 'SVIP', label: '企业 SVIP' },
                { value: 'PRO', label: '专业版 PRO' },
                { value: 'STARTER', label: '标准版 STARTER' },
              ]}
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
          <span className="model-test-result">激活码采用高熵无歧义字符生成，支持并发核销防双花。</span>
          <button type="submit" className="button button-primary" disabled={mutation.isPending}>
            <Plus size={15} /> {mutation.isPending ? '生成中…' : '立即生成激活码'}
          </button>
        </div>
      </form>
    </section>
  )
}

function EditTenantModal({
  tenant,
  onClose,
  onSaved,
}: {
  tenant: PlatformTenant
  onClose: () => void
  onSaved: () => Promise<void>
}) {
  const [planCode, setPlanCode] = useState<'STARTER' | 'PRO' | 'SVIP'>(
    (tenant.planCode === 'SVIP' || tenant.planCode === 'PRO' ? tenant.planCode : 'STARTER'),
  )
  const [status, setStatus] = useState<'ACTIVE' | 'SUSPENDED'>(tenant.status === 'SUSPENDED' ? 'SUSPENDED' : 'ACTIVE')
  const [maxMembers, setMaxMembers] = useState(String(tenant.maxMembers || 50))
  const [extendDays, setExtendDays] = useState('')
  const [permanent, setPermanent] = useState(false)
  const [error, setError] = useState('')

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
              onChange={(v) => setPlanCode(v as 'STARTER' | 'PRO' | 'SVIP')}
              options={[
                { value: 'SVIP', label: '企业 SVIP' },
                { value: 'PRO', label: '专业版 PRO' },
                { value: 'STARTER', label: '标准版 STARTER' },
              ]}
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
