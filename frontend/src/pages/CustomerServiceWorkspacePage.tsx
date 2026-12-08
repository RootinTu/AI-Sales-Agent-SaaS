import { ChatsCircle, GearSix, TelegramLogo } from '@phosphor-icons/react'
import { Link, useSearchParams } from 'react-router'
import { useCustomerServiceAccess } from '../components/messaging/use-customer-service-access'
import { FeishuPage } from './FeishuPage'
import { TelegramPage } from './TelegramPage'
import './telegram.css'

type CustomerServiceChannel = 'telegram' | 'feishu'

const LAST_CHANNEL_KEY = 'sales-agent:last-cs-channel'

function resolveChannel(param: string | null): CustomerServiceChannel {
  if (param === 'feishu') return 'feishu'
  if (param === 'telegram') return 'telegram'
  try {
    const saved = sessionStorage.getItem(LAST_CHANNEL_KEY)
    if (saved === 'feishu' || saved === 'telegram') return saved
  } catch {
    // 忽略受限存储异常
  }
  return 'telegram'
}

export function CustomerServiceWorkspacePage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const csAccess = useCustomerServiceAccess()
  const channel = resolveChannel(searchParams.get('channel'))

  function switchChannel(next: CustomerServiceChannel) {
    try {
      sessionStorage.setItem(LAST_CHANNEL_KEY, next)
    } catch {
      // 忽略受限存储异常
    }
    setSearchParams({ channel: next }, { replace: true })
  }

  return (
    <div className="cs-workspace-shell">
      <div className="cs-workspace-bar">
        <div className="cs-channel-tabs" role="tablist" aria-label="智能客服通道切换">
          <button
            type="button"
            role="tab"
            aria-selected={channel === 'telegram'}
            className={`cs-channel-tab${channel === 'telegram' ? ' is-active' : ''}`}
            onClick={() => switchChannel('telegram')}
          >
            <TelegramLogo size={16} weight="duotone" />
            <span>Telegram 外贸客服</span>
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={channel === 'feishu'}
            className={`cs-channel-tab${channel === 'feishu' ? ' is-active' : ''}`}
            onClick={() => switchChannel('feishu')}
          >
            <ChatsCircle size={16} weight="duotone" />
            <span>飞书 / Lark 客服</span>
          </button>
        </div>

        <div className="cs-workspace-bar-actions">
          <Link
            className="button button-secondary"
            to={`/app/settings?section=${channel}`}
            style={{ padding: '6px 12px', fontSize: 12.5 }}
          >
            <GearSix size={15} />通道配置
          </Link>
        </div>
      </div>

      {csAccess.isLocked ? (
        <div className="entitlement-preview-banner" role="status">
          <span className="entitlement-preview-badge">预览模式</span>
          <span>
            <strong>当前团队（{csAccess.planCode}）暂未开通「智能客服」权限</strong>
            {' · '}升级企业 SVIP 套餐后可使用 Telegram 与飞书收发及 AI 能力
          </span>
        </div>
      ) : null}

      <div className="cs-workspace-content">
        {channel === 'telegram' ? <TelegramPage embedded /> : <FeishuPage embedded />}
      </div>
    </div>
  )
}
