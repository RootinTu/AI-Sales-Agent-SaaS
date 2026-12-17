import { apiClient } from './axios-client'

export interface DesktopReleaseChannel {
  id: string
  label: string
  url: string
  recommended: boolean
  mirrored: boolean
}

export interface DesktopReleaseInfo {
  version: string
  tag: string
  publishedAt: string | null
  notes: string
  installerName: string
  githubDownloadUrl: string
  releasePageUrl: string
  manifestUrl: string
  channels: DesktopReleaseChannel[]
  source: 'live' | 'cache' | 'stale-cache' | 'fallback' | string
  checkedAt: string
}

const DEFAULT_FALLBACK_VERSION = (import.meta.env.VITE_APP_VERSION || '2.1.0').trim() || '2.1.0'
const DEFAULT_TAG = `desktop-v${DEFAULT_FALLBACK_VERSION}`
const DEFAULT_INSTALLER = `AI.Sales.Agent_${DEFAULT_FALLBACK_VERSION}_x64-setup.exe`
const DEFAULT_GITHUB_URL = `https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/${DEFAULT_TAG}/${DEFAULT_INSTALLER}`

const DEFAULT_FALLBACK_NOTES = [
  `AI Sales Agent ${DEFAULT_FALLBACK_VERSION}。`,
  '',
  '- 桌面端接入 open-computer-use@1.1.6（MIT）独立 Windows Sidecar 引擎，并在 Rust 侧实现原生 Word（.docx）读写与模板填充引擎。',
  '- 后端新增断点快照与无状态 Pause & Resume 接力协议，支持 13 项 desktop.* 工具与最大 20 步规划而不阻塞 SSE 并发线程。',
  '- 新增本机三层风控：默认关闭总开关、应用白名单、高危黑名单、授权目录沙箱（不覆盖原件）与置顶悬浮急停条（desktop-guard）。',
].join('\n')

export const FALLBACK_DESKTOP_RELEASE: DesktopReleaseInfo = {
  version: DEFAULT_FALLBACK_VERSION,
  tag: DEFAULT_TAG,
  publishedAt: null,
  notes: DEFAULT_FALLBACK_NOTES,
  installerName: DEFAULT_INSTALLER,
  githubDownloadUrl: DEFAULT_GITHUB_URL,
  releasePageUrl: `https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/tag/${DEFAULT_TAG}`,
  manifestUrl: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/latest/download/latest.json',
  channels: [
    {
      id: 'gh-proxy',
      label: '国内加速节点 1',
      url: `https://gh-proxy.com/${DEFAULT_GITHUB_URL}`,
      recommended: true,
      mirrored: true,
    },
    {
      id: 'ghfast',
      label: '国内加速节点 2',
      url: `https://ghfast.top/${DEFAULT_GITHUB_URL}`,
      recommended: false,
      mirrored: true,
    },
    {
      id: 'ghproxy-net',
      label: '国内加速节点 3',
      url: `https://ghproxy.net/${DEFAULT_GITHUB_URL}`,
      recommended: false,
      mirrored: true,
    },
    {
      id: 'mirror-ghproxy',
      label: '国内加速节点 4',
      url: `https://mirror.ghproxy.com/${DEFAULT_GITHUB_URL}`,
      recommended: false,
      mirrored: true,
    },
    {
      id: 'github-direct',
      label: 'GitHub 官方直连',
      url: DEFAULT_GITHUB_URL,
      recommended: false,
      mirrored: false,
    },
  ],
  source: 'fallback',
  checkedAt: '',
}

export async function getLatestDesktopRelease(): Promise<DesktopReleaseInfo> {
  const { data } = await apiClient.get<DesktopReleaseInfo>('/api/public/desktop/latest', {
    timeout: 8_000,
  })
  return data
}
