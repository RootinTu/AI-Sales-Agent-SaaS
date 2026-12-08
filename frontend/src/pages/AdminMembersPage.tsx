import { Buildings, Check, Key, MagnifyingGlass, Plus, ShieldCheck, SignOut, Sparkle, UserCircle, UsersThree, X } from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useMemo, useState } from 'react'
import { Link } from 'react-router'
import {
  createMember,
  getDirectoryCandidates,
  getMembers,
  getTeamTokenBudget,
  resetMemberPassword,
  revokeMemberSessions,
  updateMember,
  updateMemberTokenQuota,
  updateMemberWeComBinding,
  type AdminDirectoryCandidate,
  type AdminMember,
  type CreateMemberInput,
  type MemberRole,
  type MemberStatus,
  type TeamTokenBudget,
  type UpdateMemberInput,
} from '../api/admin-api'
import { SelectField } from '../components/forms/SelectField'
import { useAuth } from '../auth/use-auth'
import { formatCompactNumber } from '../components/assistant/assistant-session'

const roleLabels: Record<MemberRole, string> = {
  OWNER: '团队所有者',
  ADMIN: '管理员',
  MANAGER: '销售主管',
  SALES: '销售成员',
  VIEWER: '只读成员',
}

const statusLabels: Record<MemberStatus, string> = {
  INVITED: '待加入',
  ACTIVE: '正常',
  SUSPENDED: '已停用',
  LEFT: '已离开',
}

const filterRoles = [
  { value: '', label: '全部角色' },
  ...Object.entries(roleLabels).map(([value, label]) => ({ value, label })),
]

const statusOptions = [
  { value: '', label: '全部状态' },
  { value: 'ACTIVE', label: '正常' },
  { value: 'SUSPENDED', label: '已停用' },
  { value: 'LEFT', label: '已离开' },
]

export function AdminMembersPage() {
  const session = useAuth()
  const [keyword, setKeyword] = useState('')
  const [role, setRole] = useState('')
  const [status, setStatus] = useState('')
  const [page, setPage] = useState(0)
  const [editor, setEditor] = useState<AdminMember | 'create' | null>(null)
  const query = useQuery({
    queryKey: ['admin-members', keyword, role, status, page],
    queryFn: () => getMembers({ keyword: keyword.trim(), role, status, page, size: 20 }),
    placeholderData: (previous) => previous,
  })
  const budgetQuery = useQuery({
    queryKey: ['team-token-budget'],
    queryFn: getTeamTokenBudget,
  })

  function updateFilter(action: () => void) {
    action()
    setPage(0)
  }

  const budget = budgetQuery.data

  return (
    <section className="module-page admin-page">
      <header className="page-heading module-heading">
        <div>
          <p className="eyebrow">管理员控制台{session.organizationName ? ` · ${session.organizationName}` : ''}</p>
          <h1>成员管理</h1>
          <p>管理当前团队的成员账号、角色权限与 AI Token 额度，支持跨团队复用已有同事邮箱加入。</p>
        </div>
        <div className="page-actions">
          <Link className="button button-secondary" to="/app/admin/team"><Buildings size={16} />切换 / 管理团队</Link>
          <button className="button button-primary" type="button" onClick={() => setEditor('create')}><Plus size={16} />添加成员</button>
        </div>
      </header>

      <section className="surface admin-summary-strip">
        <div><span>成员总数</span><strong>{query.data?.totalElements ?? '—'}</strong></div>
        <div><span>当前筛选</span><strong>{query.data?.content.length ?? '—'}</strong></div>
        <div>
          <span>团队 Token 预算</span>
          <strong>
            {budget?.totalTokens == null
              ? '未设置'
              : `${formatCompactNumber(budget.allocatedTokens)} / ${formatCompactNumber(budget.totalTokens)}`}
          </strong>
        </div>
        <div><span>你的权限</span><strong>{roleLabels[session.role as MemberRole] ?? session.role}</strong></div>
      </section>

      <section className="surface admin-panel">
        <div className="admin-filters">
          <label className="audit-search"><MagnifyingGlass size={16} /><input aria-label="搜索成员" type="search" placeholder="搜索姓名或邮箱" value={keyword} onChange={(event) => updateFilter(() => setKeyword(event.target.value))} /></label>
          <SelectField value={role} onChange={(value) => updateFilter(() => setRole(value))} ariaLabel="筛选角色" options={filterRoles} />
          <SelectField value={status} onChange={(value) => updateFilter(() => setStatus(value))} ariaLabel="筛选状态" options={statusOptions} />
        </div>

        <div className="admin-table-wrap">
          <table className="admin-table">
            <thead><tr><th>成员</th><th>角色</th><th>状态</th><th>AI Token 额度</th><th>最近登录</th><th>加入时间</th><th /></tr></thead>
            <tbody>
              {query.data?.content.map((member) => {
                const canManageAccount = canManageMemberAccount(session.role as MemberRole, session.memberId, member)
                const canOpenEditor = canManageAccount || member.status === 'ACTIVE'
                return (
                  <tr key={member.id}>
                    <td><span className="member-identity"><i>{member.displayName.slice(0, 1)}</i><span><strong>{member.displayName}</strong><small>{member.email}{member.wecomUserId ? ` · 企微 ${member.wecomUserId}` : ''}</small></span></span></td>
                    <td><span className={`role-chip role-${member.role.toLowerCase()}`}>{member.role === 'OWNER' || member.role === 'ADMIN' ? <ShieldCheck size={13} /> : null}{roleLabels[member.role]}</span></td>
                    <td><span className={`member-status status-${member.status.toLowerCase()}`}><i />{statusLabels[member.status]}</span></td>
                    <td>
                      <div className="admin-token-cell">
                        <strong>普通：{member.allocatedTokens == null ? '未分配' : formatCompactNumber(member.allocatedTokens)}</strong>
                        <small>已用 {formatCompactNumber(member.usedTokens)}{member.remainingTokens != null ? ` · 剩 ${formatCompactNumber(member.remainingTokens)}` : ''}</small>
                        <small>向量：{member.embeddingAllocatedTokens == null ? '未单独设限' : `${formatCompactNumber(member.embeddingUsedTokens ?? 0)} / ${formatCompactNumber(member.embeddingAllocatedTokens)}`}</small>
                      </div>
                    </td>
                    <td>{formatDate(member.lastLoginAt)}</td>
                    <td>{formatDate(member.joinedAt ?? member.createdAt)}</td>
                    <td><button className="table-action" type="button" disabled={!canOpenEditor} onClick={() => setEditor(member)}>管理</button></td>
                  </tr>
                )
              })}
            </tbody>
          </table>
          {query.isPending ? <div className="audit-state">正在读取成员…</div> : null}
          {query.isError ? <div className="audit-state is-error">{query.error.message}</div> : null}
          {query.data?.content.length === 0 ? <div className="audit-state">没有符合条件的成员。</div> : null}
        </div>

        <div className="table-pagination">
          <div><strong>{query.data?.totalElements ?? 0}</strong><span>位成员</span></div>
          <div><button type="button" disabled={!query.data || query.data.first} onClick={() => setPage((value) => Math.max(0, value - 1))}>上一页</button><span>第 {(query.data?.page ?? page) + 1} 页 / 共 {Math.max(query.data?.totalPages ?? 1, 1)} 页</span><button type="button" disabled={!query.data || query.data.last} onClick={() => setPage((value) => value + 1)}>下一页</button></div>
        </div>
      </section>

      {editor ? (
        <MemberEditor
          member={editor === 'create' ? null : editor}
          actorRole={session.role as MemberRole}
          actorMemberId={session.memberId}
          budget={budget}
          onClose={() => setEditor(null)}
        />
      ) : null}
    </section>
  )
}

function canManageMemberAccount(actorRole: MemberRole, actorMemberId: string, target: AdminMember) {
  if (target.role === 'OWNER') return false
  if (target.id === actorMemberId) return false
  if (actorRole === 'ADMIN' && target.role === 'ADMIN') return false
  return true
}

function MemberEditor({
  member,
  actorRole,
  actorMemberId,
  budget,
  onClose,
}: {
  member: AdminMember | null
  actorRole: MemberRole
  actorMemberId: string
  budget?: TeamTokenBudget
  onClose: () => void
}) {
  const queryClient = useQueryClient()
  const [addMode, setAddMode] = useState<'directory' | 'create'>('directory')
  const [directorySearch, setDirectorySearch] = useState('')
  const [selectedCandidate, setSelectedCandidate] = useState<AdminDirectoryCandidate | null>(null)
  const [displayName, setDisplayName] = useState(member?.displayName ?? '')
  const [email, setEmail] = useState(member?.email ?? '')
  const [role, setRole] = useState<MemberRole>(member?.role ?? 'SALES')
  const [status, setStatus] = useState<MemberStatus>(member?.status ?? 'ACTIVE')
  const [initialPassword, setInitialPassword] = useState('')

  const directoryQuery = useQuery({
    queryKey: ['admin-directory-candidates', directorySearch],
    queryFn: () => getDirectoryCandidates(directorySearch),
    enabled: !member,
  })
  const directoryCandidates = directoryQuery.data ?? []
  const [quotaInput, setQuotaInput] = useState(member?.allocatedTokens == null ? '' : String(member.allocatedTokens))
  const [embeddingQuotaInput, setEmbeddingQuotaInput] = useState(
    member?.embeddingAllocatedTokens == null ? '' : String(member.embeddingAllocatedTokens),
  )
  const [wecomUserIdInput, setWecomUserIdInput] = useState(member?.wecomUserId ?? '')
  const [newPassword, setNewPassword] = useState('')
  const [securityMessage, setSecurityMessage] = useState('')

  const canManageAccount = member ? canManageMemberAccount(actorRole, actorMemberId, member) : true
  const maxForMember = (budget?.unallocatedTokens ?? 0) + (member?.allocatedTokens ?? 0)
  const quotaInvalid = quotaInput.trim() !== '' && (
    !/^\d+$/.test(quotaInput.trim())
    || !Number.isSafeInteger(Number(quotaInput))
    || Number(quotaInput) > 1_000_000_000_000
    || Number(quotaInput) > maxForMember
  )
  const maxEmbeddingForMember = (budget?.embeddingUnallocatedTokens ?? 0) + (member?.embeddingAllocatedTokens ?? 0)
  const embeddingQuotaInvalid = embeddingQuotaInput.trim() !== '' && (
    !/^\d+$/.test(embeddingQuotaInput.trim())
    || !Number.isSafeInteger(Number(embeddingQuotaInput))
    || Number(embeddingQuotaInput) > 1_000_000_000_000
    || Number(embeddingQuotaInput) > maxEmbeddingForMember
  )

  const roleOptions = useMemo(() => [
    ...(actorRole === 'OWNER' ? [{ value: 'ADMIN', label: '管理员' }] : []),
    { value: 'MANAGER', label: '销售主管' },
    { value: 'SALES', label: '销售成员' },
    { value: 'VIEWER', label: '只读成员' },
  ], [actorRole])

  const mutation = useMutation({
    mutationFn: () => {
      if (member) {
        return updateMember(member.id, { displayName: displayName.trim(), role, status } satisfies UpdateMemberInput)
      }
      if (addMode === 'directory' && selectedCandidate) {
        return createMember({
          displayName: selectedCandidate.displayName,
          email: selectedCandidate.email,
          role,
        } satisfies CreateMemberInput)
      }
      return createMember({
        displayName: displayName.trim(),
        email: email.trim(),
        role,
        initialPassword: initialPassword.trim() ? initialPassword : undefined,
      } satisfies CreateMemberInput)
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['admin-members'] })
      await queryClient.invalidateQueries({ queryKey: ['admin-directory-candidates'] })
      await queryClient.invalidateQueries({ queryKey: ['admin-team'] })
      await queryClient.invalidateQueries({ queryKey: ['auth-workspaces'] })
      onClose()
    },
  })

  const quotaMutation = useMutation({
    mutationFn: () => updateMemberTokenQuota(member!.id, quotaInput.trim() === '' ? null : Number(quotaInput)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['admin-members'] })
      await queryClient.invalidateQueries({ queryKey: ['team-token-budget'] })
      await queryClient.invalidateQueries({ queryKey: ['ai-model-status'] })
    },
  })

  const embeddingQuotaMutation = useMutation({
    mutationFn: () => updateMemberTokenQuota(member!.id, {
      embeddingAllocatedTokens: embeddingQuotaInput.trim() === '' ? null : Number(embeddingQuotaInput),
      updateAllocatedQuota: false,
      updateEmbeddingQuota: true,
    }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['admin-members'] })
      await queryClient.invalidateQueries({ queryKey: ['team-token-budget'] })
      await queryClient.invalidateQueries({ queryKey: ['ai-model-status'] })
    },
  })

  const wecomBindingMutation = useMutation({
    mutationFn: () => updateMemberWeComBinding(member!.id, wecomUserIdInput.trim() || null),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['admin-members'] })
    },
  })

  const resetPasswordMutation = useMutation({
    mutationFn: () => resetMemberPassword(member!.id, newPassword),
    onSuccess: () => {
      setNewPassword('')
      setSecurityMessage('已重置登录密码，该成员所有旧会话已失效。')
    },
  })

  const revokeMutation = useMutation({
    mutationFn: () => revokeMemberSessions(member!.id),
    onSuccess: (res) => {
      setSecurityMessage(`已强制下线，共吊销 ${res.revokedSessions} 个有效会话。`)
    },
  })

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canManageAccount) return
    if (!member && addMode === 'directory' && !selectedCandidate) return
    mutation.mutate()
  }

  return (
    <div className="admin-modal-backdrop" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget) onClose() }}>
      <section className="admin-modal" role="dialog" aria-modal="true" aria-labelledby="member-editor-title">
        <header><span className="drawer-title-icon"><UserCircle size={20} /></span><div><h2 id="member-editor-title">{member ? `管理成员 · ${member.displayName}` : '添加团队成员'}</h2><p>{member ? '修改成员职责、配置 AI Token 额度或执行账号安全操作。' : '可直接从你的多团队通讯录中点选已有同事加入，或创建全新账号。'}</p></div><button className="icon-button" type="button" onClick={onClose} aria-label="关闭"><X size={18} /></button></header>

        {!member ? (
          <div className="admin-add-mode-tabs" role="tablist" aria-label="添加成员方式">
            <button
              type="button"
              role="tab"
              aria-selected={addMode === 'directory'}
              className={addMode === 'directory' ? 'is-active' : ''}
              onClick={() => { setAddMode('directory'); mutation.reset() }}
            >
              <UsersThree size={15} />
              <span>从通讯录添加</span>
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={addMode === 'create'}
              className={addMode === 'create' ? 'is-active' : ''}
              onClick={() => { setAddMode('create'); mutation.reset() }}
            >
              <Plus size={15} />
              <span>新建成员账号</span>
            </button>
          </div>
        ) : null}

        <form onSubmit={submit}>
          {!member && addMode === 'directory' ? (
            <>
              <label>
                <span>搜索跨团队通讯录</span>
                <input
                  type="search"
                  aria-label="搜索通讯录同事"
                  placeholder="输入姓名或邮箱筛选其他团队同事"
                  value={directorySearch}
                  onChange={(event) => setDirectorySearch(event.target.value)}
                />
              </label>

              <div className="admin-directory-list" role="listbox" aria-label="通讯录可选同事">
                {directoryQuery.isPending ? (
                  <p className="admin-directory-empty">正在读取通讯录同事…</p>
                ) : directoryCandidates.length === 0 ? (
                  <div className="admin-directory-empty">
                    <p>{directorySearch.trim() ? '未找到匹配的通讯录同事' : '暂无可跨团队拉入的同事（你管理的其他团队成员都已在当前团队中，或尚未创建其他成员）'}</p>
                    <button type="button" className="text-link" onClick={() => setAddMode('create')}>改为新建成员账号</button>
                  </div>
                ) : (
                  directoryCandidates.map((candidate) => {
                    const selected = selectedCandidate?.userId === candidate.userId
                    return (
                      <button
                        key={candidate.userId}
                        type="button"
                        role="option"
                        aria-selected={selected}
                        className={`admin-directory-item${selected ? ' is-selected' : ''}`}
                        onClick={() => setSelectedCandidate(candidate)}
                      >
                        <span className="admin-directory-avatar">{candidate.displayName.slice(0, 1)}</span>
                        <span className="admin-directory-copy">
                          <strong>{candidate.displayName}</strong>
                          <small>{candidate.email}</small>
                          {candidate.organizationNames.length > 0 ? (
                            <em>来自：{candidate.organizationNames.join('、')}</em>
                          ) : null}
                        </span>
                        {selected ? <Check size={16} className="admin-directory-check" /> : null}
                      </button>
                    )
                  })
                )}
              </div>

              <div className="admin-form-field"><span>在本团队中的角色</span><SelectField value={role} onChange={(value) => setRole(value as MemberRole)} ariaLabel="成员角色" options={roleOptions} /></div>
              <small style={{ color: 'var(--muted)' }}>从通讯录直接加入无需重置或填写密码，同事将保留原登录密码并可直接在左上角切换团队。</small>
            </>
          ) : (
            <>
              <label><span>姓名</span><input required maxLength={120} disabled={!canManageAccount} value={displayName} onChange={(event) => setDisplayName(event.target.value)} /></label>
              <label><span>邮箱</span><input required type="email" maxLength={320} disabled={Boolean(member)} value={email} onChange={(event) => setEmail(event.target.value)} /></label>
              {canManageAccount ? (
                <>
                  <div className="admin-form-field"><span>角色</span><SelectField value={role} onChange={(value) => setRole(value as MemberRole)} ariaLabel="成员角色" options={roleOptions} /></div>
                  {member ? <div className="admin-form-field"><span>账号状态</span><SelectField value={status} onChange={(value) => setStatus(value as MemberStatus)} ariaLabel="账号状态" options={statusOptions.filter((option) => option.value)} /></div> : (
                    <label><span>初始密码（已有账号可留空）</span><input type="password" maxLength={72} autoComplete="new-password" value={initialPassword} onChange={(event) => setInitialPassword(event.target.value)} placeholder="新账号需 10 位以上含大小写字母与数字；已有邮箱可留空" /><small>若该邮箱已在其他团队注册，留空密码即可直接拉入当前团队并保留原密码。</small></label>
                  )}
                </>
              ) : (
                <p className="admin-form-hint">当前账号角色（所有者/本人/同级管理员）不支持修改基础角色与状态，但可调整 AI Token 额度。</p>
              )}
            </>
          )}
          {mutation.isError ? <p className="admin-form-error">{mutation.error.message}</p> : null}
          {canManageAccount ? (
            <footer>
              <button className="button button-secondary" type="button" onClick={onClose}>取消</button>
              <button
                className="button button-primary"
                type="submit"
                disabled={mutation.isPending || (!member && addMode === 'directory' && !selectedCandidate)}
              >
                {mutation.isPending ? '保存中…' : member ? '保存修改' : addMode === 'directory' ? '加入当前团队' : '创建成员'}
              </button>
            </footer>
          ) : null}
        </form>

        {member ? (
          <div className="admin-editor-sections">
            <section className="admin-security-box" aria-label="成员 AI Token 额度">
              <div className="admin-security-head">
                <strong><Sparkle size={15} />普通模型 Token 额度</strong>
                <small>{budget?.totalTokens == null ? '请先在团队管理设置总额' : `可分配上限 ${formatCompactNumber(maxForMember)}`}</small>
              </div>
              <div className="admin-inline-form">
                <input
                  aria-label="成员 Token 额度"
                  inputMode="numeric"
                  placeholder="留空表示未分配"
                  value={quotaInput}
                  onChange={(event) => setQuotaInput(event.target.value)}
                />
                <button
                  type="button"
                  className="button button-secondary"
                  disabled={!budget || budget.totalTokens == null || quotaInvalid || quotaMutation.isPending}
                  onClick={() => quotaMutation.mutate()}
                >
                  {quotaMutation.isPending ? '保存中…' : '保存额度'}
                </button>
              </div>
              {quotaMutation.isError ? <p className="admin-form-error">{quotaMutation.error.message}</p> : null}
              {quotaMutation.isSuccess ? <p className="admin-form-success">成员普通模型 Token 额度已更新。</p> : null}

              <div className="admin-security-head">
                <strong><Sparkle size={15} />向量模型 Token 额度</strong>
                <small>{budget?.embeddingTotalTokens == null ? '请先在团队管理设置向量总额' : `可分配上限 ${formatCompactNumber(maxEmbeddingForMember)}`}</small>
              </div>
              <div className="admin-inline-form">
                <input
                  aria-label="成员向量模型 Token 额度"
                  inputMode="numeric"
                  placeholder="留空表示未分配"
                  value={embeddingQuotaInput}
                  onChange={(event) => setEmbeddingQuotaInput(event.target.value)}
                />
                <button
                  type="button"
                  className="button button-secondary"
                  disabled={!budget || budget.embeddingTotalTokens == null || embeddingQuotaInvalid || embeddingQuotaMutation.isPending}
                  onClick={() => embeddingQuotaMutation.mutate()}
                >
                  {embeddingQuotaMutation.isPending ? '保存中…' : '保存向量额度'}
                </button>
              </div>
              {embeddingQuotaMutation.isError ? <p className="admin-form-error">{embeddingQuotaMutation.error.message}</p> : null}
              {embeddingQuotaMutation.isSuccess ? <p className="admin-form-success">成员向量模型 Token 额度已更新。</p> : null}
            </section>

            <section className="admin-security-box" aria-label="企业微信账号绑定">
              <div className="admin-security-head">
                <strong>企业微信账号绑定（UserID）</strong>
                <small>绑定后该成员可直接向企微智能机器人发文件导入线索或知识库</small>
              </div>
              <div className="admin-inline-form">
                <input
                  aria-label="企微 UserID"
                  maxLength={128}
                  placeholder="留空表示解除绑定（在企微给机器人发任意消息可查看 UserID）"
                  value={wecomUserIdInput}
                  onChange={(event) => setWecomUserIdInput(event.target.value)}
                />
                <button
                  type="button"
                  className="button button-secondary"
                  disabled={wecomBindingMutation.isPending}
                  onClick={() => wecomBindingMutation.mutate()}
                >
                  {wecomBindingMutation.isPending ? '保存中…' : '保存企微绑定'}
                </button>
              </div>
              {wecomBindingMutation.isError ? <p className="admin-form-error">{wecomBindingMutation.error.message}</p> : null}
              {wecomBindingMutation.isSuccess ? <p className="admin-form-success">成员企业微信绑定已更新。</p> : null}
            </section>

            {canManageAccount ? (
              <section className="admin-security-box" aria-label="账号安全操作">
                <div className="admin-security-head">
                  <strong><Key size={15} />账号安全与会话</strong>
                  <small>重置密码或强制下线会立即吊销有效登录态</small>
                </div>
                <div className="admin-inline-form">
                  <input
                    aria-label="重置新密码"
                    type="password"
                    minLength={10}
                    maxLength={72}
                    autoComplete="new-password"
                    placeholder="新密码（10位以上含大小写字母与数字）"
                    value={newPassword}
                    onChange={(event) => setNewPassword(event.target.value)}
                  />
                  <button
                    type="button"
                    className="button button-secondary"
                    disabled={resetPasswordMutation.isPending || newPassword.length < 10}
                    onClick={() => {
                      setSecurityMessage('')
                      resetPasswordMutation.mutate()
                    }}
                  >
                    {resetPasswordMutation.isPending ? '重置中…' : '重置密码'}
                  </button>
                </div>
                <div className="admin-security-actions">
                  <button
                    type="button"
                    className="button button-secondary"
                    disabled={revokeMutation.isPending}
                    onClick={() => {
                      setSecurityMessage('')
                      revokeMutation.mutate()
                    }}
                  >
                    <SignOut size={15} />
                    {revokeMutation.isPending ? '处理中…' : '强制下线'}
                  </button>
                </div>
                {resetPasswordMutation.isError ? <p className="admin-form-error">{resetPasswordMutation.error.message}</p> : null}
                {revokeMutation.isError ? <p className="admin-form-error">{revokeMutation.error.message}</p> : null}
                {securityMessage ? <p className="admin-form-success" role="status">{securityMessage}</p> : null}
              </section>
            ) : null}
          </div>
        ) : null}
      </section>
    </div>
  )
}

function formatDate(value: string | null) {
  if (!value) return '从未登录'
  return new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }).format(new Date(value))
}
