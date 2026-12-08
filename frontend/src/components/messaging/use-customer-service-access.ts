import { useQuery } from '@tanstack/react-query'
import * as mcpChatApi from '../../api/mcp-chat-api'
import { isDesktopClient, type AssistantCapabilities } from '../../api/mcp-chat-api'
import { useIsGuest } from '../../auth/use-auth'

const DEFAULT_LOCK_REASON = '智能客服通道（Telegram / 飞书）仅开放给桌面客户端与企业 SVIP 用户。升级企业 SVIP 套餐或下载使用桌面客户端后即可立即解锁。'

export function useCustomerServiceAccess() {
  const isGuest = useIsGuest()
  const desktopClient = isDesktopClient()

  const capabilitiesQuery = useQuery<AssistantCapabilities>({
    queryKey: ['mcp-capabilities', desktopClient],
    queryFn: () => typeof mcpChatApi.getMcpCapabilities === 'function'
      ? mcpChatApi.getMcpCapabilities()
      : Promise.resolve({
        planCode: 'STARTER',
        svip: false,
        desktopClient,
        agentModeAvailable: desktopClient,
        customerServiceAvailable: desktopClient,
        defaultMode: 'LIGHT',
        availableModes: desktopClient ? ['LIGHT', 'AGENT'] : ['LIGHT'],
        unavailableReason: desktopClient ? null : '自主 Agent 独立空间仅开放给桌面客户端和企业 SVIP 用户',
        customerServiceUnavailableReason: desktopClient ? null : DEFAULT_LOCK_REASON,
        agentCapabilities: [],
      }),
    enabled: !isGuest,
  })

  const capabilities = capabilitiesQuery.data
  const serverAllowed = capabilities?.customerServiceAvailable ?? capabilities?.agentModeAvailable
  const available = !isGuest && Boolean(serverAllowed || desktopClient)
  const isLoading = !isGuest && capabilitiesQuery.isLoading && !desktopClient
  const isLocked = isGuest || (!isLoading && !available)
  const badgeLabel = capabilities?.svip
    ? '企业 SVIP'
    : (capabilities?.desktopClient || desktopClient)
      ? '桌面端'
      : '专享'
  const unavailableReason = isGuest
    ? '游客模式仅可浏览基础 CRM 演示数据；登录企业 SVIP 账号或使用桌面客户端即可解锁智能客服工作台。'
    : (capabilities?.customerServiceUnavailableReason ?? DEFAULT_LOCK_REASON)

  return {
    available,
    isLoading,
    isLocked,
    isGuest,
    desktopClient,
    badgeLabel,
    planCode: capabilities?.planCode ?? 'STARTER',
    unavailableReason,
  }
}
