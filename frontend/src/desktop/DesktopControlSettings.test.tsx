import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const bridgeMocks = vi.hoisted(() => ({
  getPolicy: vi.fn(),
  savePolicy: vi.fn(),
  getHealth: vi.fn(),
  listApps: vi.fn(),
  getAudits: vi.fn(),
}))

vi.mock('./desktop-control-bridge', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./desktop-control-bridge')>()
  return {
    ...actual,
    getDesktopControlPolicy: bridgeMocks.getPolicy,
    saveDesktopControlPolicy: bridgeMocks.savePolicy,
    getDesktopControlHealth: bridgeMocks.getHealth,
    listRunningDesktopApps: bridgeMocks.listApps,
    getDesktopAuditLogs: bridgeMocks.getAudits,
  }
})

import { DesktopControlSettings } from './DesktopControlSettings'

function renderWithQuery() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <DesktopControlSettings />
    </QueryClientProvider>,
  )
}

describe('DesktopControlSettings', () => {
  beforeEach(() => {
    delete (window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__
    bridgeMocks.getPolicy.mockReset()
    bridgeMocks.savePolicy.mockReset()
    bridgeMocks.getHealth.mockReset()
    bridgeMocks.listApps.mockReset()
    bridgeMocks.getAudits.mockReset()
  })

  it('shows desktop-only notice when running in web browser', () => {
    renderWithQuery()
    expect(screen.getByText('仅桌面端可用')).toBeInTheDocument()
    expect(bridgeMocks.getPolicy).not.toHaveBeenCalled()
  })

  it('allows enabling desktop control, whitelisting Excel and folder, and saving policy', async () => {
    ;(window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__ = {}
    bridgeMocks.getPolicy.mockResolvedValue({
      enabled: false,
      allowedApps: [],
      allowedDirectories: [],
      approvalMode: 'STRICT',
      visionEnabled: false,
    })
    bridgeMocks.getHealth.mockResolvedValue({
      sidecarAvailable: true,
      sidecarPath: 'open-computer-use.exe',
      sidecarRunning: false,
      policyEnabled: false,
      allowedAppCount: 0,
      allowedDirectoryCount: 0,
      platform: 'windows',
    })
    bridgeMocks.getAudits.mockResolvedValue([])
    bridgeMocks.savePolicy.mockImplementation(async (policy) => policy)

    renderWithQuery()
    await waitFor(() => expect(screen.getByText('已内置 · 待命')).toBeInTheDocument())

    const user = userEvent.setup()
    await user.click(screen.getByRole('checkbox'))
    await user.click(screen.getByRole('button', { name: 'Microsoft Excel (EXCEL.EXE)' }))
    await user.type(screen.getByPlaceholderText(/输入授权文件夹绝对路径/), 'C:\\SalesDocs')
    await user.click(screen.getByRole('button', { name: /添加目录/ }))
    await user.click(screen.getByRole('button', { name: '保存本机操控策略' }))

    await waitFor(() => {
      expect(bridgeMocks.savePolicy).toHaveBeenCalledWith({
        enabled: true,
        allowedApps: ['EXCEL.EXE'],
        allowedDirectories: ['C:\\SalesDocs'],
        approvalMode: 'STRICT',
        visionEnabled: false,
      })
    })
    expect(screen.getByText('本机操控策略已保存并即时生效。')).toBeInTheDocument()
  })
})
