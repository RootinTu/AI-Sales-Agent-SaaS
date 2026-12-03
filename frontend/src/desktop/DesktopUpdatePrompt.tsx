import { ArrowClockwise, Check, CircleNotch, DownloadSimple, WarningCircle, X } from '@phosphor-icons/react'
import { invoke } from '@tauri-apps/api/core'
import { listen } from '@tauri-apps/api/event'
import { useEffect, useId, useRef, useState, type CSSProperties } from 'react'

type UpdateState = 'idle' | 'available' | 'downloading' | 'downloaded' | 'installing' | 'updated' | 'error'
type FailureStage = 'download' | 'install' | 'restart'

export interface ResumableUpdateInfo {
  version: string
  notes?: string | null
  pubDate?: string | null
  url: string
  signature: string
  sourceLabel: string
  resumedBytes: number
}

export interface UpdateProgressPayload {
  version: string
  phase: 'downloading' | 'retrying' | 'verifying' | 'ready' | string
  downloaded: number
  total: number
  percent: number
  attempt: number
  source: string
  message: string
}

interface UpdateStatus {
  state: UpdateState
  version: string
  progress: number
  downloadedBytes: number
  totalBytes: number
  sourceLabel: string
  detailMessage: string
  errorMessage: string
  failureStage: FailureStage
}

interface UpdateActions {
  retry: () => Promise<void>
  install: () => Promise<void>
}

const PROGRESS_EVENT_NAME = 'desktop-update-progress'
const checkInterval = 5 * 60_000
const checkCooldown = 60_000
const initialStatus: UpdateStatus = {
  state: 'idle',
  version: '',
  progress: 0,
  downloadedBytes: 0,
  totalBytes: 0,
  sourceLabel: '',
  detailMessage: '',
  errorMessage: '',
  failureStage: 'download',
}

declare global {
  interface Window {
    __TAURI_INTERNALS__?: unknown
  }
}

export function DesktopUpdateIndicator() {
  const [status, setStatus] = useState(initialStatus)
  const [open, setOpen] = useState(false)
  const actions = useRef<UpdateActions | null>(null)
  const container = useRef<HTMLDivElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const dialogId = useId()

  useEffect(() => {
    if (!isTauriRuntime()) return
    let disposed = false
    let checking = false
    let downloading = false
    let installing = false
    let lastCheckedAt = -Infinity
    let currentUpdate: ResumableUpdateInfo | null = null
    let snapshot = initialStatus
    let unlistenProgress: (() => void) | null = null

    function publish(change: Partial<UpdateStatus>) {
      snapshot = { ...snapshot, ...change }
      if (!disposed) setStatus(snapshot)
    }

    async function downloadUpdate() {
      if (disposed || !currentUpdate || downloading || installing) return
      const target = currentUpdate
      downloading = true
      const existingPercent = snapshot.version === target.version ? snapshot.progress : 0
      const existingBytes = snapshot.version === target.version
        ? Math.max(snapshot.downloadedBytes, target.resumedBytes)
        : target.resumedBytes
      publish({
        state: 'downloading',
        version: target.version,
        progress: existingPercent,
        downloadedBytes: existingBytes,
        sourceLabel: target.sourceLabel,
        detailMessage: existingBytes > 0
          ? `正在从本地断点（${formatMegabytes(existingBytes)}）继续下载…`
          : `正在通过「${target.sourceLabel}」下载更新包…`,
        errorMessage: '',
        failureStage: 'download',
      })
      try {
        await invoke('download_resumable_update', {
          version: target.version,
          url: target.url,
          signature: target.signature,
        })
        if (disposed) return
        publish({
          state: 'downloaded',
          progress: 100,
          detailMessage: '更新包已下载并完成 Minisign 安全验签，点击即可安装。',
          errorMessage: '',
        })
      } catch (error) {
        if (disposed) return
        publish({
          state: 'error',
          failureStage: 'download',
          errorMessage: errorText(error, '更新包下载失败，已保留断点，点击可继续续传。'),
        })
      } finally {
        downloading = false
      }
    }

    function updateInProgress() {
      return downloading || installing || snapshot.state === 'updated' || snapshot.failureStage === 'restart'
    }

    async function checkForUpdates() {
      if (disposed || checking || updateInProgress() || navigator.onLine === false) return
      // 如果之前下载因断网中断，联网后优先从本地断点续传，不必重查清单
      if (snapshot.state === 'error' && snapshot.failureStage === 'download' && currentUpdate) {
        await downloadUpdate()
        return
      }
      if (Date.now() - lastCheckedAt < checkCooldown) return
      checking = true
      lastCheckedAt = Date.now()
      try {
        const candidate = await invoke<ResumableUpdateInfo | null>('check_resumable_update')
        if (disposed || updateInProgress()) return
        if (!candidate) return
        if (candidate.version === currentUpdate?.version && snapshot.state === 'downloaded') return
        currentUpdate = candidate
        publish({
          state: 'available',
          version: candidate.version,
          progress: 0,
          downloadedBytes: candidate.resumedBytes,
          totalBytes: 0,
          sourceLabel: candidate.sourceLabel,
          detailMessage: '',
          errorMessage: '',
          failureStage: 'download',
        })
        await downloadUpdate()
      } catch (error) {
        if (!disposed) console.warn('桌面端更新检查失败，将在下次检测时重试。', error)
      } finally {
        checking = false
      }
    }

    async function restartApp() {
      if (disposed || installing) return
      installing = true
      publish({ state: 'updated', errorMessage: '' })
      try {
        const { relaunch } = await import('@tauri-apps/plugin-process')
        if (!disposed) await relaunch()
      } catch (error) {
        publish({ state: 'error', failureStage: 'restart', errorMessage: errorText(error, '自动重启失败，请手动重启应用。') })
      } finally {
        installing = false
      }
    }

    async function installUpdate() {
      const ready = snapshot.state === 'downloaded' || (snapshot.state === 'error' && snapshot.failureStage === 'install')
      if (disposed || !currentUpdate || !ready || downloading || installing) return
      const target = currentUpdate
      installing = true
      publish({ state: 'installing', errorMessage: '' })
      try {
        await invoke('install_resumable_update', {
          version: target.version,
          signature: target.signature,
        })
      } catch (error) {
        publish({ state: 'error', failureStage: 'install', errorMessage: errorText(error, '更新安装失败，请重试。') })
        return
      } finally {
        installing = false
      }
      await restartApp()
    }

    void listen<UpdateProgressPayload>(PROGRESS_EVENT_NAME, (event) => {
      if (disposed) return
      const payload = event.payload
      if (!currentUpdate || payload.version !== currentUpdate.version) return
      if (payload.phase === 'ready') {
        publish({
          state: 'downloaded',
          progress: 100,
          downloadedBytes: payload.downloaded,
          totalBytes: payload.total,
          sourceLabel: payload.source,
          detailMessage: payload.message,
          errorMessage: '',
        })
        return
      }
      publish({
        state: 'downloading',
        progress: Math.max(payload.percent, payload.phase === 'retrying' ? snapshot.progress : 0),
        downloadedBytes: payload.downloaded,
        totalBytes: payload.total,
        sourceLabel: payload.source,
        detailMessage: payload.message,
        errorMessage: '',
      })
    }).then((unlisten) => {
      if (disposed) unlisten()
      else unlistenProgress = unlisten
    }).catch(() => {})

    actions.current = {
      retry: () => (
        snapshot.failureStage === 'restart'
          ? restartApp()
          : snapshot.failureStage === 'install'
            ? installUpdate()
            : downloadUpdate()
      ),
      install: installUpdate,
    }

    function checkWhenActive() {
      if (document.visibilityState !== 'hidden') void checkForUpdates()
    }

    void checkForUpdates()
    const timer = window.setInterval(checkWhenActive, checkInterval)
    window.addEventListener('focus', checkWhenActive)
    window.addEventListener('online', checkWhenActive)
    document.addEventListener('visibilitychange', checkWhenActive)
    return () => {
      disposed = true
      actions.current = null
      window.clearInterval(timer)
      window.removeEventListener('focus', checkWhenActive)
      window.removeEventListener('online', checkWhenActive)
      document.removeEventListener('visibilitychange', checkWhenActive)
      unlistenProgress?.()
      unlistenProgress = null
    }
  }, [])

  useEffect(() => {
    if (!open) return
    function closeOutside(event: PointerEvent) {
      if (event.target instanceof Node && !container.current?.contains(event.target)) setOpen(false)
    }
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setOpen(false)
        trigger.current?.focus()
      }
    }
    document.addEventListener('pointerdown', closeOutside)
    document.addEventListener('keydown', closeOnEscape)
    return () => {
      document.removeEventListener('pointerdown', closeOutside)
      document.removeEventListener('keydown', closeOnEscape)
    }
  }, [open])

  if (!isTauriRuntime() || status.state === 'idle') return null

  const { state, version, progress, downloadedBytes, totalBytes, sourceLabel, detailMessage, errorMessage, failureStage } = status
  const failed = state === 'error'
  const ready = state === 'downloaded' || state === 'updated'
  const busy = state === 'installing' || state === 'updated'
  const label = failed ? '应用更新失败'
    : state === 'downloaded' ? `新版本 ${version} 已下载，点击安装`
    : state === 'updated' ? '更新完成，正在重启应用'
    : state === 'installing' ? `正在安装新版本 ${version}`
    : state === 'downloading' ? `正在下载新版本 ${version}${progress > 0 ? `，${progress}%` : ''}`
    : `发现新版本 ${version}`

  const transferHint = state === 'downloading' && totalBytes > 0
    ? `${formatMegabytes(downloadedBytes)} / ${formatMegabytes(totalBytes)}${sourceLabel ? ` · ${sourceLabel}` : ''}`
    : sourceLabel && state === 'downloading'
      ? sourceLabel
      : ''

  const description = failed ? errorMessage
    : state === 'downloaded' ? (detailMessage || '更新包已下载并校验，安装将在确认后开始。')
    : state === 'updated' ? '更新已安装，正在重启应用。'
    : state === 'installing' ? '正在启动安装程序，请等待应用重启。'
    : detailMessage || '正在后台通过多节点加速下载更新包（支持断点续传与自动重连）。'

  return (
    <div ref={container} className="desktop-update-indicator">
      <button
        ref={trigger}
        type="button"
        className={`icon-button desktop-update-trigger${ready ? ' is-ready' : ''}${failed ? ' is-error' : ''}`}
        title={label}
        aria-label={label}
        aria-haspopup="dialog"
        aria-expanded={open}
        aria-controls={open ? dialogId : undefined}
        onClick={() => setOpen((value) => !value)}
        style={{ '--progress': `${progress}%` } as CSSProperties}
      >
        {failed ? <WarningCircle size={20} /> : ready ? <Check size={20} /> : state === 'installing' ? <CircleNotch size={20} className="mcp-spin" /> : <DownloadSimple size={20} />}
        {state === 'downloading' && <i className="desktop-update-progress" aria-hidden />}
      </button>
      <span className="desktop-update-status" role="status" aria-live="polite">{label}</span>
      {open && (
        <div className="desktop-update-popover" id={dialogId} role="dialog" aria-label="桌面应用更新">
          <div className="desktop-update-heading">
            <strong>新版本 {version}</strong>
            <button className="icon-button" type="button" title="关闭更新详情" aria-label="关闭更新详情" onClick={() => { setOpen(false); trigger.current?.focus() }}><X size={16} /></button>
          </div>
          <p className={failed ? 'is-error' : undefined}>{description}</p>
          {transferHint ? <small className="muted-copy">{transferHint}</small> : null}
          {state === 'downloading' && <progress aria-label="更新包下载进度" max={100} value={progress > 0 ? progress : undefined} />}
          <div className="desktop-update-actions">
            <button className="button button-secondary" type="button" onClick={() => setOpen(false)}>稍后</button>
            {failed ? (
              <button className="button button-primary" type="button" onClick={() => void actions.current?.retry()}>
                <ArrowClockwise size={16} />
                {failureStage === 'restart' ? '重试重启' : failureStage === 'install' ? '重试安装' : '重试下载'}
              </button>
            ) : state === 'downloaded' || busy ? (
              <button className="button button-primary" type="button" disabled={busy} onClick={() => void actions.current?.install()}>
                <ArrowClockwise size={16} />{busy ? '正在更新' : '安装并重启'}
              </button>
            ) : null}
          </div>
        </div>
      )}
    </div>
  )
}

function isTauriRuntime() {
  return typeof window !== 'undefined' && Boolean(window.__TAURI_INTERNALS__)
}

function formatMegabytes(bytes: number) {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 MB'
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function errorText(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : typeof error === 'string' ? error : fallback
}
