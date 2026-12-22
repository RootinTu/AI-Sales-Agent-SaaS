import { invoke } from '@tauri-apps/api/core'
import { listen, type UnlistenFn } from '@tauri-apps/api/event'
import { isDesktopClient } from '../api/mcp-chat-api'

export type DesktopApprovalMode = 'STRICT' | 'SESSION_APP'

export interface DesktopControlPolicy {
  enabled: boolean
  allowedApps: string[]
  allowedDirectories: string[]
  approvalMode: DesktopApprovalMode
  visionEnabled: boolean
}

export interface DesktopToolExecutionRequest {
  runId?: string
  callId?: string
  toolName: string
  arguments: Record<string, unknown>
  approved?: boolean
  expiresAt?: string
}

export interface DesktopToolExecutionResult {
  status: 'SUCCEEDED' | 'FAILED' | 'NEED_APPROVAL' | string
  summary: string
  output: Record<string, unknown>
  requiresApproval: boolean
  approvalPreview?: Record<string, unknown> | null
  openedPath?: string | null
  elapsedMs: number
  stateInvalidated: boolean
}

export interface DesktopHealthInfo {
  sidecarAvailable: boolean
  sidecarPath?: string | null
  sidecarRunning: boolean
  policyEnabled: boolean
  allowedAppCount: number
  allowedDirectoryCount: number
  platform: string
}

export interface DesktopGuardStatus {
  active: boolean
  app?: string | null
  step?: number | null
  maxSteps?: number | null
  message: string
}

export interface DesktopAuditEntry {
  timestamp: string
  runId?: string | null
  callId?: string | null
  toolName: string
  target?: string | null
  status: string
  summary: string
  elapsedMs: number
}

export const DEFAULT_DESKTOP_CONTROL_POLICY: DesktopControlPolicy = {
  enabled: false,
  allowedApps: [],
  allowedDirectories: [],
  approvalMode: 'STRICT',
  visionEnabled: false,
}

function assertDesktop(): void {
  if (!isDesktopClient()) {
    throw new Error('仅 Tauri 桌面客户端支持本机电脑操作能力。')
  }
}

export async function getDesktopControlPolicy(): Promise<DesktopControlPolicy> {
  if (!isDesktopClient()) return DEFAULT_DESKTOP_CONTROL_POLICY
  return invoke<DesktopControlPolicy>('desktop_control_get_policy')
}

export async function saveDesktopControlPolicy(
  policy: DesktopControlPolicy,
): Promise<DesktopControlPolicy> {
  assertDesktop()
  return invoke<DesktopControlPolicy>('desktop_control_save_policy', { policy })
}

export async function getDesktopControlHealth(): Promise<DesktopHealthInfo> {
  if (!isDesktopClient()) {
    return {
      sidecarAvailable: false,
      sidecarPath: null,
      sidecarRunning: false,
      policyEnabled: false,
      allowedAppCount: 0,
      allowedDirectoryCount: 0,
      platform: 'web',
    }
  }
  return invoke<DesktopHealthInfo>('desktop_control_health')
}

export async function listRunningDesktopApps(): Promise<string[]> {
  if (!isDesktopClient()) return []
  return invoke<string[]>('desktop_control_list_running_apps')
}

export async function executeDesktopTool(
  request: DesktopToolExecutionRequest,
): Promise<DesktopToolExecutionResult> {
  if (!isDesktopClient()) {
    return {
      status: 'FAILED',
      summary: '当前运行在网页端，无法执行本机桌面操作。',
      output: { error: 'desktop_client_required' },
      requiresApproval: false,
      approvalPreview: null,
      openedPath: null,
      elapsedMs: 0,
      stateInvalidated: false,
    }
  }
  return invoke<DesktopToolExecutionResult>('desktop_control_execute', { request })
}

export async function emergencyStopDesktopControl(): Promise<void> {
  if (!isDesktopClient()) return
  await invoke<void>('desktop_control_emergency_stop')
}

export async function setDesktopGuardStatus(status: DesktopGuardStatus): Promise<void> {
  if (!isDesktopClient()) return
  await invoke<void>('desktop_control_set_guard_status', { status })
}

export async function getDesktopAuditLogs(limit = 50): Promise<DesktopAuditEntry[]> {
  if (!isDesktopClient()) return []
  return invoke<DesktopAuditEntry[]>('desktop_control_get_audit_logs', { limit })
}

export async function listenDesktopEmergencyStop(
  handler: () => void,
): Promise<UnlistenFn> {
  if (!isDesktopClient()) return () => undefined
  return listen('desktop-control-emergency-stopped', () => handler())
}
