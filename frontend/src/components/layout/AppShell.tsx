import {
  BookOpen,
  Package,
  Receipt,
  Buildings,
  CaretDown,
  ChatCircleText,
  ChatsCircle,
  ChartLineUp,
  Check,
  CheckSquareOffset,
  GearSix,
  EnvelopeSimple,
  House,
  List,
  MagnifyingGlass,
  Plus,
  Robot,
  SignOut,
  Sparkle,
  SquaresFour,
  Eye,
  FileText,
  Funnel,
  Kanban,
  PresentationChart,
  Target,
  UsersThree,
  UserList,
  Question,
  X,
  type IconProps,
} from '@phosphor-icons/react'
import { useCallback, useEffect, useRef, useState, type ComponentType } from 'react'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { getPendingApprovals } from '../../api/approvals-api'
import * as authApi from '../../api/auth-api'
import { logout, type AuthWorkspace } from '../../api/auth-api'
import { isDesktopClient } from '../../api/mcp-chat-api'
import { useAuth } from '../../auth/use-auth'
import { leaveGuestMode } from '../../auth/guest-session'
import { DesktopUpdateIndicator } from '../../desktop/DesktopUpdatePrompt'
import { DesktopWindowControls } from '../../desktop/DesktopWindowControls'
import { FollowUpNotifications } from '../followup/FollowUpNotifications'
import { FeatureGuides, type GuideMode } from '../guides/FeatureGuides'

interface NavItem {
  to: string
  label: string
  icon: ComponentType<IconProps>
}

const workNavigation: NavItem[] = [
  { to: '/app/today', label: '今日工作台', icon: House },
  { to: '/app/leads', label: '线索', icon: Funnel },
  { to: '/app/customers', label: '客户', icon: UsersThree },
  { to: '/app/opportunities', label: '商机', icon: Kanban },
  { to: '/app/follow-ups', label: '跟进任务', icon: Target },
  { to: '/app/mail', label: '客户邮件', icon: EnvelopeSimple },
  { to: '/app/approvals', label: '审批', icon: CheckSquareOffset },
]

const insightNavigation: NavItem[] = [
  { to: '/app/mcp', label: 'MCP 助手', icon: ChatCircleText },
  { to: '/app/knowledge', label: '企业知识库', icon: BookOpen },
  { to: '/app/agent-runs', label: '工作流', icon: Robot },
  { to: '/app/forecast', label: '销售预测', icon: PresentationChart },
  { to: '/app/analytics', label: '效果分析', icon: ChartLineUp },
  { to: '/app/settings', label: '设置', icon: GearSix },
]

const commercialNavigation: NavItem[] = [
  { to: '/app/products', label: '产品与价格', icon: Package },
  { to: '/app/quotes', label: '报价单', icon: Receipt },
  { to: '/app/contracts', label: '合同与回款', icon: FileText },
]

const adminNavigation: NavItem[] = [
  { to: '/app/admin/members', label: '成员管理', icon: UserList },
  { to: '/app/admin/team', label: '团队管理', icon: Buildings },
  { to: '/app/audit-logs', label: '日志管理', icon: FileText },
]

const platformNavigation: NavItem[] = [
  { to: '/app/platform', label: '平台运营', icon: Sparkle },
]

function NavigationGroup({
  label,
  items,
  onNavigate,
}: {
  label: string
  items: NavItem[]
  onNavigate?: () => void
}) {
  return (
    <div className="navigation-group">
      <p className="navigation-label">{label}</p>
      <nav className="navigation-list" aria-label={label}>
        {items.map(({ to, label: itemLabel, icon: Icon }) => (
          <NavLink
            key={to}
            to={to}
            onClick={onNavigate}
            className={({ isActive }) => `navigation-item${isActive ? ' is-active' : ''}`}
          >
            <Icon size={18} aria-hidden />
            <span>{itemLabel}</span>
          </NavLink>
        ))}
      </nav>
    </div>
  )
}

const workspaceRoleLabels: Record<string, string> = {
  OWNER: '所有者',
  ADMIN: '管理员',
  MANAGER: '主管',
  SALES: '销售',
  VIEWER: '只读',
  GUEST: '只读浏览',
}

function Sidebar({
  open,
  onClose,
  organizationId,
  organizationName,
  displayName,
  email,
  role,
  platformAdmin,
  workspaces,
  switchingWorkspaceId,
  onSwitchWorkspace,
  onManageTeams,
  onLogout,
  logoutPending,
}: {
  open: boolean
  onClose: () => void
  organizationId: string
  organizationName: string
  displayName: string
  email: string
  role: string
  platformAdmin?: boolean
  workspaces: AuthWorkspace[]
  switchingWorkspaceId: string | null
  onSwitchWorkspace: (targetOrganizationId: string) => void
  onManageTeams: () => void
  onLogout: () => void
  logoutPending: boolean
}) {
  const [workspaceMenuOpen, setWorkspaceMenuOpen] = useState(false)
  const switcherRef = useRef<HTMLDivElement>(null)
  const guestMode = role === 'GUEST'
  const canManageTeams = role === 'OWNER' || role === 'ADMIN'
  const roleLabel = workspaceRoleLabels[role] ?? '销售成员'

  useEffect(() => {
    if (!workspaceMenuOpen) return
    function handleOutside(event: MouseEvent) {
      if (switcherRef.current && !switcherRef.current.contains(event.target as Node)) {
        setWorkspaceMenuOpen(false)
      }
    }
    function handleEsc(event: KeyboardEvent) {
      if (event.key === 'Escape') setWorkspaceMenuOpen(false)
    }
    document.addEventListener('mousedown', handleOutside)
    document.addEventListener('keydown', handleEsc)
    return () => {
      document.removeEventListener('mousedown', handleOutside)
      document.removeEventListener('keydown', handleEsc)
    }
  }, [workspaceMenuOpen])

  return (
    <aside className={`app-sidebar${open ? ' is-open' : ''}`} aria-label="应用导航">
      <div className="sidebar-brand">
        <span className="sidebar-drawer-title">导航菜单</span>
        <button className="icon-button sidebar-close" type="button" onClick={onClose} aria-label="关闭导航">
          <X size={18} />
        </button>
      </div>

      <div className="workspace-switcher-wrap" ref={switcherRef}>
        <button
          className={`workspace-switcher${workspaceMenuOpen ? ' is-open' : ''}`}
          type="button"
          disabled={guestMode || Boolean(switchingWorkspaceId)}
          aria-expanded={!guestMode && workspaceMenuOpen}
          aria-haspopup={guestMode ? undefined : 'menu'}
          title={guestMode ? '登录后可切换或创建团队工作区' : '点击切换工作区或管理团队'}
          onClick={() => {
            if (!guestMode) setWorkspaceMenuOpen((prev) => !prev)
          }}
        >
          <span className="workspace-avatar">{organizationName.slice(0, 1)}</span>
          <span>
            <small>{workspaces.length > 1 ? `工作区 · ${workspaces.length} 个团队` : '当前工作区'}</small>
            <strong>{switchingWorkspaceId ? '正在切换工作区…' : organizationName}</strong>
          </span>
          <CaretDown size={14} aria-hidden />
        </button>

        {!guestMode && workspaceMenuOpen ? (
          <div className="workspace-menu" role="menu" aria-label="切换团队工作区">
            <div className="workspace-menu-head">
              <span>我的团队工作区</span>
              <small>{workspaces.length || 1} 个</small>
            </div>
            <div className="workspace-menu-list">
              {(workspaces.length > 0 ? workspaces : [{
                id: organizationId,
                slug: '',
                name: organizationName,
                role,
                planCode: '',
                timezone: '',
                locale: '',
                totalMembers: 0,
                activeMembers: 0,
                current: true,
                createdAt: '',
              }]).map((ws) => {
                const active = ws.id === organizationId || ws.current
                return (
                  <button
                    key={ws.id}
                    type="button"
                    role="menuitemradio"
                    aria-checked={active}
                    className={`workspace-menu-item${active ? ' is-active' : ''}`}
                    disabled={Boolean(switchingWorkspaceId)}
                    onClick={() => {
                      setWorkspaceMenuOpen(false)
                      if (!active) onSwitchWorkspace(ws.id)
                    }}
                  >
                    <span className="workspace-menu-avatar">{ws.name.slice(0, 1)}</span>
                    <span className="workspace-menu-copy">
                      <strong>{ws.name}</strong>
                      <small>
                        {workspaceRoleLabels[ws.role] ?? ws.role}
                        {ws.planCode ? ` · ${ws.planCode}` : ''}
                        {ws.totalMembers > 0 ? ` · ${ws.totalMembers} 人` : ''}
                      </small>
                    </span>
                    {active ? <Check size={14} className="workspace-menu-check" aria-hidden /> : null}
                  </button>
                )
              })}
            </div>
            {canManageTeams ? (
              <div className="workspace-menu-footer">
                <button
                  type="button"
                  role="menuitem"
                  className="workspace-menu-manage"
                  onClick={() => {
                    setWorkspaceMenuOpen(false)
                    onManageTeams()
                    onClose()
                  }}
                >
                  <Plus size={14} aria-hidden />
                  <span>创建新团队 / 管理全部团队</span>
                </button>
              </div>
            ) : null}
          </div>
        ) : null}
      </div>

      <div className="sidebar-navigation">
        <NavigationGroup label="销售工作" items={workNavigation} onNavigate={onClose} />
        <NavigationGroup label="报价与成交" items={commercialNavigation} onNavigate={onClose} />
        <NavigationGroup label="智能工具与管理" items={insightNavigation} onNavigate={onClose} />
        {role === 'OWNER' || role === 'ADMIN' ? (
          <NavigationGroup label="管理员" items={adminNavigation} onNavigate={onClose} />
        ) : null}
        {platformAdmin ? (
          <NavigationGroup label="平台超管" items={platformNavigation} onNavigate={onClose} />
        ) : null}
      </div>

      <div className="sidebar-footer">
        <span className="user-avatar" aria-hidden>{displayName.slice(0, 1)}</span>
        <span className="sidebar-user-copy" title={email}>
          <strong>{displayName}</strong>
          <small>{roleLabel}</small>
        </span>
        <button
          className="sidebar-logout"
          type="button"
          onClick={onLogout}
          disabled={logoutPending}
          aria-label={role === 'GUEST' ? '退出游客模式' : '退出登录'}
          title={role === 'GUEST' ? '退出游客模式' : '退出登录'}
        ><SignOut size={17} /></button>
      </div>
    </aside>
  )
}

export function AppShell() {
  const [sidebarOpen, setSidebarOpen] = useState(false)
  const [mobileSearchOpen, setMobileSearchOpen] = useState(false)
  const [search, setSearch] = useState('')
  const [agentNotice, setAgentNotice] = useState('')
  const searchRef = useRef<HTMLInputElement>(null)
  const location = useLocation()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const session = useAuth()
  const guestMode = session.role === 'GUEST'
  const desktopClient = isDesktopClient()
  const isAgentWorkspace = location.pathname.startsWith('/app/agent') && !location.pathname.startsWith('/app/agent-runs')
  const isCustomerServiceWorkspace = location.pathname.startsWith('/app/customer-service')
    || location.pathname.startsWith('/app/telegram')
    || location.pathname.startsWith('/app/feishu')
  const isStandaloneWorkspace = isAgentWorkspace || isCustomerServiceWorkspace
  const lastBusinessPathRef = useRef('/app/today')

  useEffect(() => {
    if (!isStandaloneWorkspace && location.pathname.startsWith('/app')) {
      const target = `${location.pathname}${location.search}`
      lastBusinessPathRef.current = target
      try {
        sessionStorage.setItem('sales-agent:last-business-path', target)
      } catch {
        // 忽略受限存储异常。
      }
    }
  }, [isStandaloneWorkspace, location.pathname, location.search])

  useEffect(() => {
    function shortcut(event: KeyboardEvent) {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        if (isStandaloneWorkspace) return
        event.preventDefault()
        setMobileSearchOpen(true)
        searchRef.current?.focus()
        requestAnimationFrame(() => searchRef.current?.focus())
      }
      if (event.key === 'Escape') { setSearch(''); setSidebarOpen(false); setMobileSearchOpen(false) }
    }
    document.addEventListener('keydown', shortcut)
    return () => document.removeEventListener('keydown', shortcut)
  }, [isStandaloneWorkspace])

  const [guideMode, setGuideMode] = useState<GuideMode>(() => session.role === 'GUEST' && sessionStorage.getItem('sales-agent:guest-guide-seen') !== 'true' ? 'catalog' : null)
  const closeGuide = useCallback(() => { sessionStorage.setItem('sales-agent:guest-guide-seen', 'true'); setGuideMode(null) }, [])

  const approvalsQuery = useQuery({
    queryKey: ['approvals', 'topbar', 'PENDING'],
    queryFn: getPendingApprovals,
    enabled: !guestMode,
    staleTime: 30_000,
    refetchInterval: 30_000,
  })
  const workspacesQuery = useQuery<AuthWorkspace[]>({
    queryKey: ['auth-workspaces', session.userId],
    queryFn: () => typeof authApi.getMyWorkspaces === 'function'
      ? authApi.getMyWorkspaces()
      : Promise.resolve([]),
    enabled: !guestMode,
    retry: false,
    staleTime: 60_000,
  })
  const switchWorkspaceMutation = useMutation({
    mutationFn: (targetOrganizationId: string) => authApi.switchWorkspace(targetOrganizationId),
    onSuccess: async (nextSession) => {
      await queryClient.cancelQueries()
      queryClient.removeQueries({
        predicate: (query) => query.queryKey[0] !== 'auth-session' && query.queryKey[0] !== 'auth-workspaces',
      })
      queryClient.setQueryData(['auth-session'], nextSession)
      try {
        sessionStorage.removeItem('sales-agent:last-business-path')
      } catch {
        // 忽略受限存储异常。
      }
      setSearch('')
      setAgentNotice('')
      const nextIsAdmin = nextSession.role === 'OWNER' || nextSession.role === 'ADMIN'
      if (!nextIsAdmin && (location.pathname.startsWith('/app/admin') || location.pathname.startsWith('/app/audit-logs'))) {
        navigate('/app/today', { replace: true })
      }
      if (!nextSession.platformAdmin && location.pathname.startsWith('/app/platform')) {
        navigate('/app/today', { replace: true })
      }
      setSidebarOpen(false)
    },
    onError: (error) => {
      setAgentNotice(error instanceof Error ? error.message : '切换工作区失败，请稍后重试')
    },
  })
  const logoutMutation = useMutation({
    mutationFn: logout,
    onSettled: () => {
      queryClient.clear()
      try {
        sessionStorage.removeItem('sales-agent:last-business-path')
      } catch {
        // 忽略受限存储异常。
      }
      navigate('/login', { replace: true })
    },
  })

  function exitSession() {
    if (guestMode) {
      leaveGuestMode()
      queryClient.clear()
      navigate('/login', { replace: true })
      return
    }
    logoutMutation.mutate()
  }

  const appVersion = import.meta.env.VITE_APP_VERSION || '1.5.0'

  function handleSwitchToBusiness() {
    setMobileSearchOpen(false)
    setAgentNotice('')
    if (!isStandaloneWorkspace) return
    navigate(lastBusinessPathRef.current || '/app/today')
  }

  function handleSwitchToAgent() {
    setSidebarOpen(false)
    setMobileSearchOpen(false)
    setAgentNotice('')
    if (!isAgentWorkspace) {
      navigate('/app/agent')
    }
  }

  function handleSwitchToCustomerService() {
    setSidebarOpen(false)
    setMobileSearchOpen(false)
    setAgentNotice('')
    if (!isCustomerServiceWorkspace) {
      navigate('/app/customer-service')
    }
  }

  const searchResults = [...workNavigation, ...commercialNavigation, ...insightNavigation,
    ...(['OWNER', 'ADMIN'].includes(session.role) ? adminNavigation : [])]
    .filter(item => item.label.toLowerCase().includes(search.trim().toLowerCase()))
  const pendingApprovals = approvalsQuery.data?.totalElements ?? 0

  return (
    <div className={`app-shell${guestMode ? ' is-guest' : ''}${isStandaloneWorkspace ? ' is-agent-workspace' : ''}${desktopClient ? ' is-desktop' : ''}`}>
      <header className="app-topbar" data-tauri-drag-region={desktopClient ? '' : undefined}>
        <div className="topbar-left" data-tauri-drag-region={desktopClient ? '' : undefined}>
          {!isStandaloneWorkspace ? (
            <button
              className="icon-button mobile-menu"
              type="button"
              data-tauri-drag-region="false"
              onClick={() => setSidebarOpen(true)}
              aria-label="打开导航"
            >
              <List size={20} />
            </button>
          ) : null}

          <div className="topbar-brand" data-tauri-drag-region={desktopClient ? '' : undefined}>
            <span className="topbar-brand-mark"><img src="/brand-mark.png" alt="" /></span>
            <span className="topbar-brand-copy">
              <strong>AI Sales Agent</strong>
              <small>v{appVersion}</small>
            </span>
          </div>

          <nav className="topbar-workspace-switch" role="tablist" aria-label="工作空间切换" data-tauri-drag-region="false">
            <button
              type="button"
              role="tab"
              aria-selected={!isStandaloneWorkspace}
              className={!isStandaloneWorkspace ? 'is-active' : ''}
              onClick={handleSwitchToBusiness}
            >
              <SquaresFour size={15} />
              <span>CRM</span>
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={isAgentWorkspace}
              className={isAgentWorkspace ? 'is-active' : ''}
              title="切换到 Agent 模式工作空间"
              onClick={handleSwitchToAgent}
            >
              <Robot size={15} />
              <span>Agent模式</span>
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={isCustomerServiceWorkspace}
              className={isCustomerServiceWorkspace ? 'is-active' : ''}
              title="切换到智能客服工作空间（Telegram / 飞书）"
              onClick={handleSwitchToCustomerService}
            >
              <ChatsCircle size={15} />
              <span>智能客服</span>
            </button>
          </nav>

          {!isStandaloneWorkspace ? (
            <div
              className={`feature-search${mobileSearchOpen ? ' is-mobile-open' : ''}`}
              data-tauri-drag-region="false"
              onBlur={event => {
                if (!event.currentTarget.contains(event.relatedTarget)) {
                  setSearch('')
                  setMobileSearchOpen(false)
                }
              }}
            >
              <label className="global-search">
                <MagnifyingGlass size={17} aria-hidden />
                <input
                  ref={searchRef}
                  type="search"
                  placeholder="搜索功能，如报价、邮件、客户"
                  aria-label="搜索功能"
                  value={search}
                  onChange={event => setSearch(event.target.value)}
                  onKeyDown={event => {
                    if (event.key === 'Enter' && search.trim() && searchResults[0]) {
                      navigate(searchResults[0].to)
                      setSearch('')
                      setMobileSearchOpen(false)
                    }
                  }}
                />
                <kbd>Ctrl K</kbd>
                <button
                  type="button"
                  className="mobile-search-close"
                  aria-label="关闭功能搜索"
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => { setSearch(''); setMobileSearchOpen(false) }}
                >
                  <X size={15} />
                </button>
              </label>
              {search.trim() && <nav className="feature-search-results" aria-label="功能搜索结果">
                {searchResults.length ? searchResults.map(({ to, label, icon: Icon }) => <NavLink key={to} to={to} onClick={() => { setSearch(''); setMobileSearchOpen(false) }}><Icon size={18} /><span>{label}</span></NavLink>) : <p>未找到匹配功能，请尝试其他关键词。</p>}
              </nav>}
            </div>
          ) : null}
        </div>

        <div className="topbar-drag-spacer" data-tauri-drag-region={desktopClient ? '' : undefined} />

        <div className="topbar-actions" data-tauri-drag-region="false">
          {!isStandaloneWorkspace ? (
            <button
              className="mobile-search-toggle"
              type="button"
              title="搜索功能"
              aria-label="展开功能搜索"
              aria-expanded={mobileSearchOpen}
              onClick={() => {
                setMobileSearchOpen((open) => {
                  const next = !open
                  if (next) requestAnimationFrame(() => searchRef.current?.focus())
                  return next
                })
              }}
            >
              <MagnifyingGlass size={17} />
            </button>
          ) : null}
          <button className="feature-guide-topbar" type="button" title="查看所有功能的详细使用引导" aria-label="打开功能使用指南" onClick={() => setGuideMode('catalog')}><Question size={18} /><span>功能指南</span></button>
          {guestMode ? (
            <span className="environment-pill is-guest">
              <Eye size={14} />游客只读
            </span>
          ) : null}
          <DesktopUpdateIndicator />
          <FollowUpNotifications pendingApprovals={pendingApprovals} guest={guestMode} />
          <span className="topbar-avatar" aria-label={session.displayName}>{session.displayName.slice(0, 1)}</span>
          <DesktopWindowControls />
        </div>
      </header>

      {!isStandaloneWorkspace ? (
        <>
          <Sidebar
            open={sidebarOpen}
            onClose={() => setSidebarOpen(false)}
            organizationId={session.organizationId}
            organizationName={session.organizationName}
            displayName={session.displayName}
            email={session.email}
            role={session.role}
            platformAdmin={session.platformAdmin}
            workspaces={workspacesQuery.data ?? []}
            switchingWorkspaceId={switchWorkspaceMutation.isPending ? (switchWorkspaceMutation.variables ?? null) : null}
            onSwitchWorkspace={(targetId) => switchWorkspaceMutation.mutate(targetId)}
            onManageTeams={() => navigate('/app/admin/team')}
            onLogout={exitSession}
            logoutPending={logoutMutation.isPending}
          />
          {sidebarOpen ? (
            <button
              className="sidebar-backdrop"
              type="button"
              aria-label="关闭导航"
              onClick={() => setSidebarOpen(false)}
            />
          ) : null}
        </>
      ) : null}

      <div className="shell-content">
        {guestMode ? (
          <div className="guest-readonly-banner" role="status">
            <span><Eye size={15} />游客模式 · 所有业务数据均为演示内容，修改和实际执行已禁用。</span>
            <div className="guest-banner-actions"><button type="button" onClick={() => setGuideMode('current')}><Question size={15} />本页引导</button><button type="button" onClick={() => setGuideMode('catalog')}>功能目录</button><button type="button" onClick={exitSession}>登录后使用完整功能</button></div>
          </div>
        ) : null}

        {agentNotice ? (
          <div className="topbar-agent-notice" role="status">
            <span>{agentNotice}</span>
            <button type="button" aria-label="关闭提示" onClick={() => setAgentNotice('')}><X size={13} /></button>
          </div>
        ) : null}

        <main className={`app-main${isAgentWorkspace ? ' is-agent-main' : ''}`}>
          <Outlet />
        </main>
      </div>
      <FeatureGuides mode={guideMode} onClose={closeGuide} role={session.role} userId={session.userId} />
    </div>
  )
}
