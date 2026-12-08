import { useQuery } from '@tanstack/react-query'
import * as mcpChatApi from '../../api/mcp-chat-api'
import { isDesktopClient, type AssistantCapabilities } from '../../api/mcp-chat-api'
import { useIsGuest } from '../../auth/use-auth'

const DEFAULT_LOCK_REASON = '当前团队暂未开通智能客服权限，仅支持界面预览；升级企业 SVIP 套餐后即可操作实际功能。'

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
        customerServiceAvailable: false,
        defaultMode: 'LIGHT',
        availableModes: desktopClient ? ['LIGHT', 'AGENT'] : ['LIGHT'],
        unavailableReason: desktopClient ? null : '自主 Agent 独立空间仅开放给桌面客户端和企业 SVIP 用户',
        customerServiceUnavailableReason: DEFAULT_LOCK_REASON,
        agentCapabilities: [],
      }),
    enabled: !isGuest,
  })

  const capabilities = capabilitiesQuery.data
  const available = !isGuest && Boolean(capabilities?.customerServiceAvailable ?? capabilities?.svip)
  const isLoading = !isGuest && capabilitiesQuery.isLoading
  const isLocked = isGuest || (!isLoading && !available)
  const badgeLabel = capabilities?.svip ? '企业 SVIP' : '未开通'
  const unavailableReason = isGuest
    ? '游客模式仅可预览智能客服界面；登录企业 SVIP 团队账号后即可使用全部收发与 AI 客服能力。'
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
