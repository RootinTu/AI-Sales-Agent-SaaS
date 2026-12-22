import { CheckCircle, Desktop, FolderOpen, Plus, ShieldCheck, Trash, WarningCircle } from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useContext, useState } from 'react'
import { isDesktopClient } from '../api/mcp-chat-api'
import { AuthContext } from '../auth/auth-context'
import {
  DEFAULT_DESKTOP_CONTROL_POLICY,
  getDesktopAuditLogs,
  getDesktopControlHealth,
  getDesktopControlPolicy,
  listRunningDesktopApps,
  saveDesktopControlPolicy,
  type DesktopApprovalMode,
  type DesktopControlPolicy,
} from './desktop-control-bridge'

const PRESET_APPS = [
  { id: 'msedge.exe', label: 'Microsoft Edge' },
  { id: 'chrome.exe', label: 'Google Chrome' },
  { id: 'EXCEL.EXE', label: 'Microsoft Excel' },
  { id: 'WPS.exe', label: 'WPS Office' },
  { id: 'WeChat.exe', label: '微信' },
  { id: 'WXWork.exe', label: '企业微信' },
  { id: 'Foxmail.exe', label: 'Foxmail' },
  { id: 'OUTLOOK.EXE', label: 'Outlook' },
]

export function DesktopControlSettings() {
  const desktop = isDesktopClient()
  const session = useContext(AuthContext)
  const isGuest = session?.role === 'GUEST'
  const isViewer = session?.role === 'VIEWER'
  const readOnly = isGuest || isViewer
  const canQueryLocal = desktop && !isGuest
  const queryClient = useQueryClient()

  const policyQuery = useQuery({
    queryKey: ['desktop-control-policy', session?.memberId ?? 'local'],
    queryFn: getDesktopControlPolicy,
    enabled: canQueryLocal,
  })
  const healthQuery = useQuery({
    queryKey: ['desktop-control-health', session?.memberId ?? 'local'],
    queryFn: getDesktopControlHealth,
    enabled: canQueryLocal,
  })
  const auditsQuery = useQuery({
    queryKey: ['desktop-control-audits', session?.memberId ?? 'local'],
    queryFn: () => getDesktopAuditLogs(20),
    enabled: canQueryLocal,
  })

  const [editedDraft, setEditedDraft] = useState<DesktopControlPolicy | null>(null)
  const [customApp, setCustomApp] = useState('')
  const [newDir, setNewDir] = useState('')
  const [scannedApps, setScannedApps] = useState<string[]>([])
  const [scanError, setScanError] = useState('')
  const [saveMessage, setSaveMessage] = useState('')
  const [showAudits, setShowAudits] = useState(false)

  const draft = editedDraft ?? policyQuery.data ?? DEFAULT_DESKTOP_CONTROL_POLICY
  const updateDraft = (updater: (current: DesktopControlPolicy) => DesktopControlPolicy) => {
    setEditedDraft((prev) => updater(prev ?? policyQuery.data ?? DEFAULT_DESKTOP_CONTROL_POLICY))
  }

  const saveMutation = useMutation({
    mutationFn: (policy: DesktopControlPolicy) => {
      if (readOnly) {
        return Promise.reject(new Error(isGuest ? '游客模式为只读演示，禁止修改本机安全策略。' : '只读成员禁止修改本机安全策略。'))
      }
      return saveDesktopControlPolicy(policy)
    },
    onSuccess: (saved) => {
      setEditedDraft(saved)
      setSaveMessage('本机操控策略已保存并即时生效。')
      void queryClient.invalidateQueries({ queryKey: ['desktop-control-policy'] })
      void queryClient.invalidateQueries({ queryKey: ['desktop-control-health'] })
    },
    onError: (err) => {
      setSaveMessage(err instanceof Error ? err.message : '保存失败')
    },
  })

  const scanMutation = useMutation({
    mutationFn: () => {
      if (readOnly) {
        return Promise.reject(new Error(isGuest ? '游客模式为只读演示，禁止扫描本机运行应用。' : '只读成员禁止扫描本机运行应用。'))
      }
      return listRunningDesktopApps()
    },
    onSuccess: (items) => {
      setScanError('')
      setScannedApps(items.map((line) => line.split(' -- ')[0]?.trim()).filter(Boolean))
    },
    onError: (err) => {
      setScanError(err instanceof Error ? err.message : '扫描运行中应用失败')
    },
  })

  if (!desktop) {
    return (
      <section className="surface settings-section" id="desktop-settings">
        <div className="panel-header">
          <div>
            <h2>本机电脑操作（桌面客户端专享）</h2>
            <p>当前正在网页浏览器中访问，网页端出于安全边界限制无法控制本机软件或本地文件。</p>
          </div>
          <span className="status-badge status-muted">仅桌面端可用</span>
        </div>
        <div className="settings-form">
          <p className="field-hint">
            请安装并登录 Windows 桌面客户端（Tauri App），即可开启自主 Agent 本机浏览器、Excel 填表与 Word（.docx）模板填充并自动在 Word 打开预览。
          </p>
          <div style={{ marginTop: 12 }}>
            <a className="button button-secondary" href="/welcome#download">
              前往下载 Windows 桌面端
            </a>
          </div>
        </div>
      </section>
    )
  }

  function toggleApp(appId: string) {
    setSaveMessage('')
    updateDraft((prev) => {
      const exists = prev.allowedApps.some((item) => item.toLowerCase() === appId.toLowerCase())
      return {
        ...prev,
        allowedApps: exists
          ? prev.allowedApps.filter((item) => item.toLowerCase() !== appId.toLowerCase())
          : [...prev.allowedApps, appId],
      }
    })
  }

  function handleAddCustomApp() {
    const trimmed = customApp.trim()
    if (!trimmed) return
    updateDraft((prev) => {
      if (prev.allowedApps.some((item) => item.toLowerCase() === trimmed.toLowerCase())) {
        return prev
      }
      return { ...prev, allowedApps: [...prev.allowedApps, trimmed] }
    })
    setCustomApp('')
    setSaveMessage('')
  }

  function handleAddDirectory() {
    const trimmed = newDir.trim()
    if (!trimmed) return
    updateDraft((prev) => {
      if (prev.allowedDirectories.some((item) => item.toLowerCase() === trimmed.toLowerCase())) {
        return prev
      }
      return { ...prev, allowedDirectories: [...prev.allowedDirectories, trimmed] }
    })
    setNewDir('')
    setSaveMessage('')
  }

  function handleRemoveDirectory(dir: string) {
    updateDraft((prev) => ({
      ...prev,
      allowedDirectories: prev.allowedDirectories.filter((item) => item !== dir),
    }))
    setSaveMessage('')
  }

  const health = healthQuery.data

  return (
    <section className="surface settings-section" id="desktop-settings">
      <div className="panel-header">
        <div>
          <h2>本机电脑操作与文档协同</h2>
          <p>
            仅授权白名单内的桌面应用与文件夹可供自主 Agent 操作；所有写入/改文档均受人工审核保护，且支持置顶悬浮急停。
          </p>
        </div>
        <span className={`status-badge ${readOnly ? 'status-muted' : draft.enabled ? 'status-success' : 'status-muted'}`}>
          {!readOnly && draft.enabled ? <CheckCircle size={11} /> : null}
          {isGuest ? '游客只读' : isViewer ? '只读成员' : draft.enabled ? '已开启' : '默认关闭'}
        </span>
      </div>

      <div className="settings-form">
        {readOnly ? (
          <div className="entitlement-preview-banner" role="status" style={{ marginBottom: 16 }}>
            <span className="entitlement-preview-badge">{isGuest ? '游客只读' : '只读权限'}</span>
            <span>
              {isGuest
                ? '游客模式为只读演示态，已阻断读取其他账号本机策略与审计日志，且禁止修改本机安全策略；请登录正式账号后配置。'
                : '当前账号为只读成员（VIEWER），仅可查看本机操控策略，禁止修改与保存。'}
            </span>
          </div>
        ) : null}
        <div className="settings-hub-meta" style={{ marginBottom: 16 }}>
          <div>
            <span>本地操控引擎（Sidecar）</span>
            <strong>
              {isGuest
                ? '游客模式已隐藏本机状态'
                : healthQuery.isPending
                  ? '检测中…'
                  : health?.sidecarAvailable
                    ? (health.sidecarRunning ? '已内置 · 运行中' : '已内置 · 待命')
                    : '未找到内置引擎'}
            </strong>
          </div>
          <div>
            <span>已授权应用 / 目录</span>
            <strong>{isGuest ? '登录后查看' : `${draft.allowedApps.length} 个应用 · ${draft.allowedDirectories.length} 个目录`}</strong>
          </div>
        </div>

        <label className="checkbox-row" style={{ display: 'flex', alignItems: 'center', gap: 10, marginBottom: 16 }}>
          <input
            type="checkbox"
            checked={draft.enabled}
            disabled={readOnly}
            onChange={(event) => {
              if (readOnly) return
              updateDraft((prev) => ({ ...prev, enabled: event.target.checked }))
              setSaveMessage('')
            }}
          />
          <span>
            <strong>启用本机电脑操作（实验性）</strong>
            <small style={{ display: 'block', color: 'var(--text-muted)' }}>
              开启后，桌面端自主 Agent 空间可调用本机白名单应用与 Word（.docx）模板引擎，并在生成 Word 后自动在本机 Word 打开预览。
            </small>
          </span>
        </label>

        <div className="field-group" style={{ marginBottom: 18 }}>
          <label htmlFor="desktop-approval-mode">人工审核确认策略</label>
          <select
            id="desktop-approval-mode"
            value={draft.approvalMode}
            disabled={readOnly}
            onChange={(event) => {
              if (readOnly) return
              updateDraft((prev) => ({ ...prev, approvalMode: event.target.value as DesktopApprovalMode }))
              setSaveMessage('')
            }}
          >
            <option value="STRICT">严格逐次确认（推荐：每次点击、填表、改文档均弹窗批准）</option>
            <option value="SESSION_APP">单次任务信任（允许在单次任务中对已确认应用免重复弹窗）</option>
          </select>
        </div>

        <div className="field-group" style={{ marginBottom: 18 }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 }}>
            <label style={{ margin: 0 }}><Desktop size={14} style={{ marginRight: 6 }} />允许操作的应用白名单</label>
            <button
              type="button"
              className="button button-secondary"
              disabled={readOnly || scanMutation.isPending}
              onClick={() => scanMutation.mutate()}
            >
              {scanMutation.isPending ? '扫描中…' : '扫描当前运行应用'}
            </button>
          </div>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, marginBottom: 10 }}>
            {PRESET_APPS.map((app) => {
              const active = draft.allowedApps.some((item) => item.toLowerCase() === app.id.toLowerCase())
              return (
                <button
                  key={app.id}
                  type="button"
                  aria-pressed={active}
                  disabled={readOnly}
                  className={`button ${active ? 'button-primary' : 'button-secondary'}`}
                  onClick={() => toggleApp(app.id)}
                >
                  {app.label} ({app.id})
                </button>
              )
            })}
            {scannedApps
              .filter((name) => !PRESET_APPS.some((p) => p.id.toLowerCase() === name.toLowerCase()))
              .map((name) => {
                const active = draft.allowedApps.some((item) => item.toLowerCase() === name.toLowerCase())
                return (
                  <button
                    key={name}
                    type="button"
                    aria-pressed={active}
                    disabled={readOnly}
                    className={`button ${active ? 'button-primary' : 'button-secondary'}`}
                    onClick={() => toggleApp(name)}
                  >
                    {name}
                  </button>
                )
              })}
          </div>
          {scanError ? <p className="field-error">{scanError}</p> : null}
          <div style={{ display: 'flex', gap: 8 }}>
            <input
              type="text"
              placeholder="手动添加进程名，如 et.exe"
              value={customApp}
              disabled={readOnly}
              onChange={(event) => setCustomApp(event.target.value)}
            />
            <button type="button" className="button button-secondary" disabled={readOnly} onClick={handleAddCustomApp}>
              <Plus size={14} /> 添加应用
            </button>
          </div>
          {draft.allowedApps.length > 0 ? (
            <p className="field-hint" style={{ marginTop: 6 }}>
              当前已放行：{draft.allowedApps.join('、')}
            </p>
          ) : (
            <p className="field-hint" style={{ marginTop: 6 }}>
              尚未添加应用白名单，系统级终端/注册表/密码管理器已硬编码永久禁止。
            </p>
          )}
        </div>

        <div className="field-group" style={{ marginBottom: 18 }}>
          <label><FolderOpen size={14} style={{ marginRight: 6 }} />授权文档目录白名单（用于 Word .docx 读写与本机自动打开）</label>
          <p className="field-hint" style={{ marginBottom: 8 }}>
            Word 写入工具强制另存为新文件（如 <code>*_AI生成.docx</code>），绝不覆盖原文件，保存后默认自动在本机 Word 中打开供核对。
          </p>
          <div style={{ display: 'flex', gap: 8, marginBottom: 8 }}>
            <input
              type="text"
              placeholder="输入授权文件夹绝对路径，例如 C:\\Users\\xx\\Documents\\报价模板"
              value={newDir}
              disabled={readOnly}
              onChange={(event) => setNewDir(event.target.value)}
            />
            <button type="button" className="button button-secondary" disabled={readOnly} onClick={handleAddDirectory}>
              <Plus size={14} /> 添加目录
            </button>
          </div>
          {draft.allowedDirectories.length > 0 ? (
            <ul style={{ listStyle: 'none', padding: 0, margin: 0, display: 'grid', gap: 6 }}>
              {draft.allowedDirectories.map((dir) => (
                <li
                  key={dir}
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    padding: '6px 10px',
                    borderRadius: 8,
                    background: 'var(--bg-subtle, rgba(148, 163, 184, 0.1))',
                  }}
                >
                  <code>{dir}</code>
                  <button
                    type="button"
                    className="button button-secondary"
                    aria-label={`移除目录 ${dir}`}
                    disabled={readOnly}
                    onClick={() => handleRemoveDirectory(dir)}
                  >
                    <Trash size={13} />
                  </button>
                </li>
              ))}
            </ul>
          ) : (
            <p className="field-hint">未配置目录白名单时，Agent 无法读取或生成本地 Word 文档。</p>
          )}
        </div>

        {saveMessage ? (
          <p role="status" style={{ display: 'flex', alignItems: 'center', gap: 6, marginBottom: 12 }}>
            {saveMutation.isError ? <WarningCircle size={15} /> : <ShieldCheck size={15} />}
            {saveMessage}
          </p>
        ) : null}

        <div style={{ display: 'flex', gap: 10, alignItems: 'center' }}>
          <button
            type="button"
            className="button button-primary"
            disabled={readOnly || saveMutation.isPending}
            title={isGuest ? '游客模式不能修改本机操控策略' : undefined}
            onClick={() => saveMutation.mutate(draft)}
          >
            {saveMutation.isPending ? '保存中…' : '保存本机操控策略'}
          </button>
          <button
            type="button"
            className="button button-secondary"
            disabled={isGuest}
            title={isGuest ? '游客模式不能查看其他账号本机审计日志' : undefined}
            onClick={() => {
              if (isGuest) return
              setShowAudits((v) => !v)
              void auditsQuery.refetch()
            }}
          >
            {showAudits ? '收起本地审计日志' : '查看最近本地审计日志'}
          </button>
        </div>

        {showAudits ? (
          <div style={{ marginTop: 16 }}>
            {(auditsQuery.data ?? []).length === 0 ? (
              <p className="field-hint">暂无本机操作审计日志。</p>
            ) : (
              <div style={{ display: 'grid', gap: 6, maxHeight: 240, overflowY: 'auto' }}>
                {(auditsQuery.data ?? []).map((entry, idx) => (
                  <div
                    key={`${entry.timestamp}-${idx}`}
                    style={{
                      padding: '8px 10px',
                      borderRadius: 8,
                      border: '1px solid var(--border-subtle, rgba(148,163,184,0.2))',
                      fontSize: 12,
                    }}
                  >
                    <strong>{entry.toolName}</strong> · {entry.status} · {entry.elapsedMs}ms
                    {entry.target ? ` · 目标：${entry.target}` : ''}
                    <div style={{ color: 'var(--text-muted)' }}>{entry.summary}</div>
                  </div>
                ))}
              </div>
            )}
          </div>
        ) : null}
      </div>
    </section>
  )
}
