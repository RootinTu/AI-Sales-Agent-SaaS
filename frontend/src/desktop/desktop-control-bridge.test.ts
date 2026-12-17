import { beforeEach, describe, expect, it, vi } from 'vitest'

const tauriMocks = vi.hoisted(() => ({
  invoke: vi.fn(),
  listen: vi.fn(),
}))

vi.mock('@tauri-apps/api/core', () => ({ invoke: tauriMocks.invoke }))
vi.mock('@tauri-apps/api/event', () => ({ listen: tauriMocks.listen }))

import {
  DEFAULT_DESKTOP_CONTROL_POLICY,
  emergencyStopDesktopControl,
  executeDesktopTool,
  getDesktopControlHealth,
  getDesktopControlPolicy,
  saveDesktopControlPolicy,
  setDesktopGuardStatus,
} from './desktop-control-bridge'

describe('desktop-control-bridge', () => {
  beforeEach(() => {
    tauriMocks.invoke.mockReset()
    tauriMocks.listen.mockReset()
    delete (window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__
  })

  it('returns safe fallbacks on non-desktop web client', async () => {
    expect(await getDesktopControlPolicy()).toEqual(DEFAULT_DESKTOP_CONTROL_POLICY)

    const health = await getDesktopControlHealth()
    expect(health.sidecarAvailable).toBe(false)
    expect(health.platform).toBe('web')

    const res = await executeDesktopTool({
      toolName: 'desktop.docx_read',
      arguments: { path: 'C:/docs/a.docx' },
    })
    expect(res.status).toBe('FAILED')
    expect(res.output.error).toBe('desktop_client_required')
    expect(tauriMocks.invoke).not.toHaveBeenCalled()
  })

  it('invokes Tauri commands for policy, execution, guard, and emergency stop on desktop', async () => {
    ;(window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__ = {}

    tauriMocks.invoke.mockImplementation(async (cmd: string) => {
      if (cmd === 'desktop_control_save_policy') {
        return {
          enabled: true,
          allowedApps: ['EXCEL.EXE'],
          allowedDirectories: ['C:\\SalesDocs'],
          approvalMode: 'STRICT',
          visionEnabled: false,
        }
      }
      if (cmd === 'desktop_control_execute') {
        return {
          status: 'SUCCEEDED',
          summary: '已基于模板生成 Word 文档并打开',
          output: { openedInLocalApp: true },
          requiresApproval: false,
          approvalPreview: null,
          openedPath: 'C:\\SalesDocs\\报价单_AI生成.docx',
          elapsedMs: 42,
          stateInvalidated: false,
        }
      }
      return undefined
    })

    const saved = await saveDesktopControlPolicy({
      enabled: true,
      allowedApps: ['EXCEL.EXE'],
      allowedDirectories: ['C:\\SalesDocs'],
      approvalMode: 'STRICT',
      visionEnabled: false,
    })
    expect(saved.enabled).toBe(true)

    const execRes = await executeDesktopTool({
      runId: 'run-1',
      callId: 'call-1',
      toolName: 'desktop.docx_fill_template',
      arguments: { sourcePath: 'C:\\SalesDocs\\报价模板.docx', openAfterSave: true },
      approved: true,
    })
    expect(execRes.status).toBe('SUCCEEDED')
    expect(execRes.openedPath).toBe('C:\\SalesDocs\\报价单_AI生成.docx')

    await setDesktopGuardStatus({
      active: true,
      app: 'EXCEL.EXE',
      step: 2,
      maxSteps: 25,
      message: '正在读取表格报价数据',
    })
    expect(tauriMocks.invoke).toHaveBeenCalledWith('desktop_control_set_guard_status', {
      status: {
        active: true,
        app: 'EXCEL.EXE',
        step: 2,
        maxSteps: 25,
        message: '正在读取表格报价数据',
      },
    })

    await emergencyStopDesktopControl()
    expect(tauriMocks.invoke).toHaveBeenCalledWith('desktop_control_emergency_stop')
  })
})
