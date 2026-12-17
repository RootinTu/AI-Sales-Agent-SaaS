import { Navigate } from 'react-router'
import { isDesktopClient } from '../api/mcp-chat-api'
import { LandingPage } from '../pages/LandingPage'

/**
 * 根路径分流入口：Tauri 桌面客户端直达工作台，网页浏览器展示产品与下载引导页。
 */
export function RootEntry() {
  if (isDesktopClient()) {
    return <Navigate to="/app/today" replace />
  }
  return <LandingPage />
}
