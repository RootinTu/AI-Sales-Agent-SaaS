import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { StrictMode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { DesktopUpdateIndicator, type ResumableUpdateInfo, type UpdateProgressPayload } from './DesktopUpdatePrompt'

const tauriMocks = vi.hoisted(() => ({
  invoke: vi.fn(),
  listen: vi.fn(),
  relaunch: vi.fn(),
  progressHandler: null as ((event: { payload: UpdateProgressPayload }) => void) | null,
}))

vi.mock('@tauri-apps/api/core', () => ({ invoke: tauriMocks.invoke }))
vi.mock('@tauri-apps/api/event', () => ({ listen: tauriMocks.listen }))
vi.mock('@tauri-apps/plugin-process', () => ({ relaunch: tauriMocks.relaunch }))

const interval = 5 * 60_000

function available(version = '1.6.9', resumedBytes = 0): ResumableUpdateInfo {
  return {
    version,
    notes: '更新说明',
    pubDate: '2026-12-03T07:00:00Z',
    url: `https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v${version}/AI.Sales.Agent_${version}_x64-setup.exe`,
    signature: 'sig-base64',
    sourceLabel: '加速节点 1',
    resumedBytes,
  }
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (error: unknown) => void
  const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no })
  return { promise, resolve, reject }
}

async function advance(ms = 0) {
  await act(async () => { await vi.advanceTimersByTimeAsync(ms) })
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('__TAURI_INTERNALS__', {})
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible')
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true)
  tauriMocks.progressHandler = null
  tauriMocks.invoke.mockReset().mockImplementation(async (command: string) => {
    if (command === 'check_resumable_update') return null
    if (command === 'download_resumable_update') return { version: '1.6.9', filePath: 'setup.exe', totalBytes: 10_485_760, source: '加速节点 1', resumed: false }
    if (command === 'install_resumable_update') return undefined
    return null
  })
  tauriMocks.listen.mockReset().mockImplementation(async (_event: string, handler: (event: { payload: UpdateProgressPayload }) => void) => {
    tauriMocks.progressHandler = handler
    return () => {
      if (tauriMocks.progressHandler === handler) tauriMocks.progressHandler = null
    }
  })
  tauriMocks.relaunch.mockReset().mockResolvedValue(undefined)
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('desktop application resumable updates', () => {
  it('does not call native updater commands in a browser', async () => {
    vi.stubGlobal('__TAURI_INTERNALS__', undefined)
    const view = render(<DesktopUpdateIndicator />)
    await advance(interval)
    expect(tauriMocks.invoke).not.toHaveBeenCalled()
    expect(view.container).toBeEmptyDOMElement()
  })

  it('tracks resumable progress across mirror retries and switches to ready only after verification', async () => {
    const update = available('1.6.9')
    const transfer = deferred<unknown>()
    let checkCount = 0
    tauriMocks.invoke.mockImplementation((command: string) => {
      if (command === 'check_resumable_update') {
        checkCount += 1
        return Promise.resolve(checkCount === 1 ? null : update)
      }
      if (command === 'download_resumable_update') return transfer.promise
      if (command === 'install_resumable_update') return Promise.resolve(undefined)
      return Promise.resolve(null)
    })

    render(<DesktopUpdateIndicator />)
    await advance()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()

    await advance(interval)
    expect(checkCount).toBe(2)

    act(() => {
      tauriMocks.progressHandler?.({
        payload: {
          version: '1.6.9',
          phase: 'downloading',
          downloaded: 4 * 1024 * 1024,
          total: 10 * 1024 * 1024,
          percent: 40,
          attempt: 1,
          source: '加速节点 1',
          message: '正在通过「加速节点 1」下载更新包…',
        },
      })
    })
    const downloading = screen.getByRole('button', { name: '正在下载新版本 1.6.9，40%' })
    expect(downloading).not.toHaveClass('is-ready')

    // 模拟网络波动自动切换节点断点重连：进度保持 40% 不归零
    act(() => {
      tauriMocks.progressHandler?.({
        payload: {
          version: '1.6.9',
          phase: 'retrying',
          downloaded: 4 * 1024 * 1024,
          total: 10 * 1024 * 1024,
          percent: 40,
          attempt: 2,
          source: '加速节点 2',
          message: '网络波动，2 秒后切换至「加速节点 2」从 40% 断点续传…',
        },
      })
    })
    expect(screen.getByRole('button', { name: '正在下载新版本 1.6.9，40%' })).toBeInTheDocument()

    await act(async () => transfer.resolve({ version: '1.6.9', filePath: 'setup.exe', totalBytes: 10 * 1024 * 1024, source: '加速节点 2', resumed: true }))
    const ready = screen.getByRole('button', { name: '新版本 1.6.9 已下载，点击安装' })
    expect(ready).toHaveClass('is-ready')

    fireEvent.click(ready)
    expect(screen.getByRole('dialog', { name: '桌面应用更新' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '安装并重启' }))
    await advance()
    expect(tauriMocks.invoke).toHaveBeenCalledWith('install_resumable_update', {
      version: '1.6.9',
      signature: 'sig-base64',
    })
    expect(tauriMocks.relaunch).toHaveBeenCalledTimes(1)
  })

  it('automatically resumes download from saved checkpoint when network comes back online', async () => {
    const update = available('1.6.9')
    let downloadCalls = 0
    tauriMocks.invoke.mockImplementation((command: string) => {
      if (command === 'check_resumable_update') return Promise.resolve(update)
      if (command === 'download_resumable_update') {
        downloadCalls += 1
        if (downloadCalls === 1) {
          return Promise.reject('加速节点 1 连接中断（已自动保留 4.0 MB 断点）')
        }
        return Promise.resolve({ version: '1.6.9', filePath: 'setup.exe', totalBytes: 10 * 1024 * 1024, source: '加速节点 2', resumed: true })
      }
      return Promise.resolve(null)
    })

    render(<DesktopUpdateIndicator />)
    await advance()
    fireEvent.click(screen.getByRole('button', { name: '应用更新失败' }))
    expect(screen.getByText(/已自动保留 4\.0 MB 断点/)).toBeInTheDocument()

    // 模拟网络恢复触发 online 事件，直接续传而无需等待冷却或重新查清单
    fireEvent(window, new Event('online'))
    await advance()
    expect(downloadCalls).toBe(2)
    expect(screen.getByRole('button', { name: '新版本 1.6.9 已下载，点击安装' })).toHaveClass('is-ready')
  })

  it('retries installation and restart separately without re-downloading', async () => {
    const update = available('1.6.9')
    let downloadCalls = 0
    let installCalls = 0
    tauriMocks.invoke.mockImplementation((command: string) => {
      if (command === 'check_resumable_update') return Promise.resolve(update)
      if (command === 'download_resumable_update') {
        downloadCalls += 1
        return Promise.resolve({ version: '1.6.9', filePath: 'setup.exe', totalBytes: 1024, source: '加速节点 1', resumed: false })
      }
      if (command === 'install_resumable_update') {
        installCalls += 1
        if (installCalls === 1) return Promise.reject(new Error('安装被取消'))
        return Promise.resolve(undefined)
      }
      return Promise.resolve(null)
    })
    tauriMocks.relaunch.mockRejectedValueOnce(new Error('重启失败'))

    render(<DesktopUpdateIndicator />)
    await advance()
    fireEvent.click(screen.getByRole('button', { name: /已下载/ }))
    fireEvent.click(screen.getByRole('button', { name: '安装并重启' }))
    await advance()
    expect(screen.getByText('安装被取消')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: '重试安装' }))
    await advance()
    expect(screen.getByText('重启失败')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: '重试重启' }))
    await advance()
    expect(downloadCalls).toBe(1)
    expect(installCalls).toBe(2)
    expect(tauriMocks.relaunch).toHaveBeenCalledTimes(2)
  })

  it('does not duplicate downloads in React StrictMode', async () => {
    const update = available('1.6.9')
    let downloadCalls = 0
    tauriMocks.invoke.mockImplementation((command: string) => {
      if (command === 'check_resumable_update') return Promise.resolve(update)
      if (command === 'download_resumable_update') {
        downloadCalls += 1
        return Promise.resolve({ version: '1.6.9', filePath: 'setup.exe', totalBytes: 1024, source: '加速节点 1', resumed: false })
      }
      return Promise.resolve(null)
    })
    render(<StrictMode><DesktopUpdateIndicator /></StrictMode>)
    await advance()
    expect(downloadCalls).toBe(1)
    expect(screen.getByRole('button', { name: /已下载/ })).toBeInTheDocument()
  })
})
