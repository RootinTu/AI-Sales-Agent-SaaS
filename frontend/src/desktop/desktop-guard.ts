import { invoke } from '@tauri-apps/api/core'
import { listen } from '@tauri-apps/api/event'
import type { DesktopGuardStatus } from './desktop-control-bridge'

const titleEl = document.getElementById('guard-title')
const subEl = document.getElementById('guard-sub')
const stopBtn = document.getElementById('guard-stop-btn') as HTMLButtonElement | null

function renderStatus(status: DesktopGuardStatus) {
  if (titleEl) {
    const stepText =
      status.step && status.maxSteps
        ? `第 ${status.step}/${status.maxSteps} 步`
        : status.step
          ? `第 ${status.step} 步`
          : '执行中'
    titleEl.textContent = status.app
      ? `AI 正在操作 [${status.app}] · ${stepText}`
      : `AI 正在操控本机 · ${stepText}`
  }
  if (subEl) {
    subEl.textContent = status.message || '执行受控桌面任务…'
  }
}

async function handleEmergencyStop() {
  if (stopBtn) stopBtn.disabled = true
  try {
    await invoke('desktop_control_emergency_stop')
  } finally {
    if (stopBtn) stopBtn.disabled = false
  }
}

stopBtn?.addEventListener('click', () => {
  void handleEmergencyStop()
})

window.addEventListener('keydown', (event) => {
  if (event.key === 'Escape') {
    void handleEmergencyStop()
  }
})

void listen<DesktopGuardStatus>('desktop-guard-status', (event) => {
  renderStatus(event.payload)
})
