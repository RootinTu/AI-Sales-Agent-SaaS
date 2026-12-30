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

/**
 * 已在 GitHub Releases 正式验证发布的历史桌面安装包版本。
 * 严格与应用构建版本（package.json / VITE_APP_VERSION）分离：
 * 严禁使用 VITE_APP_VERSION 推断正式版安装包版本，避免开发候选版本在发布接口异常时被误显示为可下载正式版。
 */
export const VERIFIED_PUBLISHED_DESKTOP_VERSION = '2.1.3'
const VERIFIED_TAG = `desktop-v${VERIFIED_PUBLISHED_DESKTOP_VERSION}`
const VERIFIED_INSTALLER = `AI.Sales.Agent_${VERIFIED_PUBLISHED_DESKTOP_VERSION}_x64-setup.exe`
const VERIFIED_GITHUB_URL = `https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/${VERIFIED_TAG}/${VERIFIED_INSTALLER}`

const VERIFIED_FALLBACK_NOTES = [
  `AI Sales Agent ${VERIFIED_PUBLISHED_DESKTOP_VERSION}（已验证历史正式版）。`,
  '',
  '- 修复 Windows 桌面端关闭主窗口后隐藏 desktop-guard 窗口残留导致的后台进程无法退出问题。',
  '- 修复智能客服（Telegram / 飞书）默认桌面窗口高度下消息滚动引起的顶部裁切问题。',
  '- 修复效果分析趋势图纵轴刻度重复问题，并优化设置子页面切换自动回顶。',
].join('\n')

export const FALLBACK_DESKTOP_RELEASE: DesktopReleaseInfo = {
  version: VERIFIED_PUBLISHED_DESKTOP_VERSION,
  tag: VERIFIED_TAG,
  publishedAt: null,
  notes: VERIFIED_FALLBACK_NOTES,
  installerName: VERIFIED_INSTALLER,
  githubDownloadUrl: VERIFIED_GITHUB_URL,
  releasePageUrl: `https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/tag/${VERIFIED_TAG}`,
  manifestUrl: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/latest/download/latest.json',
  channels: [
    {
      id: 'gh-proxy',
      label: '国内加速节点 1',
      url: `https://gh-proxy.com/${VERIFIED_GITHUB_URL}`,
      recommended: true,
      mirrored: true,
    },
    {
      id: 'ghfast',
      label: '国内加速节点 2',
      url: `https://ghfast.top/${VERIFIED_GITHUB_URL}`,
      recommended: false,
      mirrored: true,
    },
    {
      id: 'ghproxy-net',
      label: '国内加速节点 3',
      url: `https://ghproxy.net/${VERIFIED_GITHUB_URL}`,
      recommended: false,
      mirrored: true,
    },
    {
      id: 'mirror-ghproxy',
      label: '国内加速节点 4',
      url: `https://mirror.ghproxy.com/${VERIFIED_GITHUB_URL}`,
      recommended: false,
      mirrored: true,
    },
    {
      id: 'github-direct',
      label: 'GitHub 官方直连',
      url: VERIFIED_GITHUB_URL,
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
