import {
  Check,
  CheckCircle,
  Copy,
  LinkBreak,
  LinkSimple,
  PlugsConnected,
  TelegramLogo,
  WarningCircle,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useState } from 'react'
import {
  bindTelegramWebhook,
  getTelegramAccount,
  saveTelegramAccount,
  testTelegramAccount,
  unbindTelegramWebhook,
  type TelegramAccount,
} from '../../api/telegram-api'
import { useAuth, useIsGuest } from '../../auth/use-auth'

function TelegramAccountForm({ account, disabled }: { account: TelegramAccount; disabled: boolean }) {
  const queryClient = useQueryClient()
  const [botToken, setBotToken] = useState('')
  const [apiBaseUrl, setApiBaseUrl] = useState(account.apiBaseUrl || 'https://api.telegram.org')
  const [welcomeMessage, setWelcomeMessage] = useState(account.welcomeMessage ?? '')
  const [enabled, setEnabled] = useState(account.enabled)
  const [pollingEnabled, setPollingEnabled] = useState(account.pollingEnabled)
  const defaultWebhook = typeof window !== 'undefined' && window.location.origin.startsWith('https://')
    ? `${window.location.origin}${account.recommendedWebhookPath}`
    : `https://your-domain.com${account.recommendedWebhookPath}`
  const [webhookUrl, setWebhookUrl] = useState(account.webhookUrl || defaultWebhook)
  const [copiedKey, setCopiedKey] = useState<'link' | 'webhook' | null>(null)

  const saveMutation = useMutation({
    mutationFn: saveTelegramAccount,
    onSuccess: (saved) => {
      queryClient.setQueryData(['telegram-account'], saved)
      setBotToken('')
      setApiBaseUrl(saved.apiBaseUrl)
      setWelcomeMessage(saved.welcomeMessage ?? '')
      setEnabled(saved.enabled)
      setPollingEnabled(saved.pollingEnabled)
      testMutation.reset()
    },
  })

  const testMutation = useMutation({
    mutationFn: testTelegramAccount,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['telegram-account'] })
    },
  })

  const bindWebhookMutation = useMutation({
    mutationFn: bindTelegramWebhook,
    onSuccess: (saved) => {
      queryClient.setQueryData(['telegram-account'], saved)
      setPollingEnabled(saved.pollingEnabled)
      if (saved.webhookUrl) setWebhookUrl(saved.webhookUrl)
    },
  })

  const unbindWebhookMutation = useMutation({
    mutationFn: unbindTelegramWebhook,
    onSuccess: (saved) => {
      queryClient.setQueryData(['telegram-account'], saved)
      setPollingEnabled(saved.pollingEnabled)
    },
  })

  function handleSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    saveMutation.mutate({
      botToken: botToken.trim() || undefined,
      apiBaseUrl: apiBaseUrl.trim() || 'https://api.telegram.org',
      welcomeMessage: welcomeMessage.trim() || undefined,
      enabled,
      pollingEnabled,
      version: account.version,
    })
  }

  async function copyText(text: string, key: 'link' | 'webhook') {
    try {
      await navigator.clipboard.writeText(text)
      setCopiedKey(key)
      window.setTimeout(() => setCopiedKey(null), 1800)
    } catch {
      // 忽略剪贴板受限环境
    }
  }

  const busy = disabled || saveMutation.isPending || testMutation.isPending || bindWebhookMutation.isPending || unbindWebhookMutation.isPending
  const statusText = testMutation.isSuccess
    ? testMutation.data.message
    : testMutation.isError
      ? testMutation.error.message
      : saveMutation.isSuccess
        ? 'Telegram Bot 配置已加密保存。'
        : saveMutation.isError
          ? saveMutation.error.message
          : bindWebhookMutation.isSuccess
            ? 'Webhook 绑定成功，海外客户消息将实时推送。'
            : bindWebhookMutation.isError
              ? bindWebhookMutation.error.message
              : unbindWebhookMutation.isSuccess
                ? '已解绑 Webhook 并切回轮询拉取模式。'
                : unbindWebhookMutation.isError
                  ? unbindWebhookMutation.error.message
                  : account.lastError
                    ? `最近异常：${account.lastError}`
                    : account.botUsername
                      ? `已绑定机器人 @${account.botUsername}（免费通道，无需审核）`
                      : '在 Telegram 中搜索 @BotFather 发送 /newbot 获取 Token，粘贴保存后测试连接。'

  const isStatusError = testMutation.isError || saveMutation.isError || bindWebhookMutation.isError || unbindWebhookMutation.isError || Boolean(account.lastError)

  return (
    <div className="telegram-settings-stack">
      <div className="telegram-guide-strip">
        <div className="telegram-guide-step">
          <strong>1. 创建 Bot（30 秒）</strong>
          <span>在 Telegram 搜索 <code>@BotFather</code>，发送 <code>/newbot</code> 设置名称与用户名。</span>
        </div>
        <div className="telegram-guide-step">
          <strong>2. 粘贴 Token 并测试</strong>
          <span>复制 <code>123456:ABC-xxx</code> 格式 Token 粘贴下方保存，点击「测试连接」。</span>
        </div>
        <div className="telegram-guide-step">
          <strong>3. 分享获客直达链接</strong>
          <span>把生成的 <code>t.me/你的Bot</code> 放到官网、名片或展会二维码，客户点击即可询盘。</span>
        </div>
      </div>

      {account.botLink ? (
        <div className="telegram-bot-link-card">
          <div>
            <span className="telegram-bot-link-eyebrow">海外客户直达获客链接</span>
            <strong>{account.botLink}</strong>
            <small>买家点击后发送 /start 或任意消息，将自动进入左侧「Telegram」客户工作台。</small>
          </div>
          <button
            type="button"
            className="button button-secondary"
            onClick={() => void copyText(account.botLink!, 'link')}
          >
            {copiedKey === 'link' ? <><Check size={14} />已复制</> : <><Copy size={14} />复制获客链接</>}
          </button>
        </div>
      ) : null}

      <form className="settings-form" onSubmit={handleSave}>
        <label>
          <span>Telegram Bot Token</span>
          <input
            aria-label="Telegram Bot Token"
            type="password"
            maxLength={256}
            autoComplete="new-password"
            value={botToken}
            disabled={busy}
            onChange={(event) => setBotToken(event.target.value)}
            placeholder={account.hasBotToken ? '已 AES-GCM 加密保存，留空表示不修改' : '例如：7920412345:AAH...'}
          />
          <small>{account.hasBotToken ? 'Token 已加密存储，页面不会明文回显。' : '首次保存必填，由 @BotFather 创建机器人后生成。'}</small>
        </label>

        <label>
          <span>Telegram API 地址（可选反代）</span>
          <input
            aria-label="Telegram API 地址"
            type="url"
            required
            maxLength={300}
            value={apiBaseUrl}
            disabled={busy}
            onChange={(event) => setApiBaseUrl(event.target.value)}
            placeholder="https://api.telegram.org"
          />
          <small>海外服务器保持默认即可；国内服务器可填免费 Cloudflare Worker 反代地址。</small>
        </label>

        <label className="field-span-2">
          <span>新买家自动欢迎语（收到 /start 时触发）</span>
          <textarea
            aria-label="新买家自动欢迎语"
            rows={3}
            maxLength={2000}
            value={welcomeMessage}
            disabled={busy}
            onChange={(event) => setWelcomeMessage(event.target.value)}
            placeholder="Hello! Thanks for reaching out. Please share the products, quantity, and destination port..."
          />
          <small>海外客户首次点击 t.me 链接触发 /start 时自动回复，引导对方留下采购型号、数量和目的港；留空则不自动回复。</small>
        </label>

        <div className="settings-toggle-row">
          <label>
            <input
              type="checkbox"
              checked={enabled}
              disabled={busy}
              onChange={(event) => setEnabled(event.target.checked)}
            />
            <span>启用 Telegram 客服通道</span>
          </label>
          <label>
            <input
              type="checkbox"
              checked={pollingEnabled}
              disabled={busy}
              onChange={(event) => setPollingEnabled(event.target.checked)}
            />
            <span>开启后台轮询拉取（无需公网 HTTPS 域名，每 15 秒自动同步）</span>
          </label>
        </div>

        <div className="settings-form-actions">
          <span className={`model-test-result${isStatusError ? ' is-error' : ''}`} role="status">
            {statusText}
          </span>
          <button
            className="button button-secondary"
            type="button"
            disabled={busy || !account.hasBotToken}
            onClick={() => testMutation.mutate()}
          >
            <PlugsConnected size={15} />
            {testMutation.isPending ? '正在测试…' : '测试连接（getMe）'}
          </button>
          <button
            className="button button-primary"
            type="submit"
            disabled={busy || (!account.hasBotToken && !botToken.trim())}
          >
            {saveMutation.isPending ? '保存中…' : '保存配置'}
          </button>
        </div>
      </form>

      <div className="settings-subpanel">
        <div className="settings-subpanel-header">
          <div>
            <h3>Webhook 实时推送（进阶 · 可选）</h3>
            <p>如果后端部署在公网 HTTPS 域名下，可一键绑定 Webhook 实现毫秒级收信；本地或内网部署保持上方的「后台轮询拉取」即可，无需绑定 Webhook。</p>
          </div>
          <span className={`status-badge ${account.webhookUrl ? 'status-success' : 'status-muted'}`}>
            {account.webhookUrl ? '已绑定 Webhook' : '轮询模式'}
          </span>
        </div>

        <div className="telegram-webhook-row">
          <label className="telegram-webhook-input">
            <span>公网 HTTPS Webhook 回调地址</span>
            <input
              aria-label="Webhook 回调地址"
              type="url"
              maxLength={500}
              value={webhookUrl}
              disabled={busy}
              onChange={(event) => setWebhookUrl(event.target.value)}
              placeholder={`https://your-domain.com${account.recommendedWebhookPath}`}
            />
          </label>
          <div className="telegram-webhook-actions">
            <button
              type="button"
              className="button button-secondary"
              disabled={busy || !webhookUrl.trim()}
              onClick={() => void copyText(webhookUrl.trim(), 'webhook')}
            >
              {copiedKey === 'webhook' ? <><Check size={14} />已复制</> : <><Copy size={14} />复制地址</>}
            </button>
            <button
              type="button"
              className="button button-secondary"
              disabled={busy || !account.hasBotToken || !webhookUrl.trim().startsWith('https://')}
              onClick={() => bindWebhookMutation.mutate(webhookUrl.trim())}
            >
              <LinkSimple size={15} />
              {bindWebhookMutation.isPending ? '绑定中…' : '一键绑定 Webhook'}
            </button>
            {account.webhookUrl ? (
              <button
                type="button"
                className="button button-secondary"
                disabled={busy}
                onClick={() => unbindWebhookMutation.mutate()}
              >
                <LinkBreak size={15} />
                {unbindWebhookMutation.isPending ? '解绑中…' : '解绑切回轮询'}
              </button>
            ) : null}
          </div>
        </div>
      </div>
    </div>
  )
}

export function TelegramAccountSettings() {
  const isGuest = useIsGuest()
  const session = useAuth()
  const canEdit = !isGuest && ['OWNER', 'ADMIN', 'MANAGER', 'SALES'].includes(session.role)
  const accountQuery = useQuery({
    queryKey: ['telegram-account'],
    queryFn: getTelegramAccount,
  })
  const account = accountQuery.data

  const badgeLabel = accountQuery.isPending
    ? '读取中'
    : isGuest
      ? '演示配置'
      : account?.enabled && account.botUsername
        ? `@${account.botUsername}`
        : account?.enabled
          ? '已开启'
          : account?.hasBotToken
            ? '未开启'
            : '待配置'

  const badgeClass = account?.enabled && !isGuest
    ? account.lastError ? 'status-error' : 'status-success'
    : accountQuery.isError
      ? 'status-error'
      : 'status-muted'

  return (
    <section className="surface settings-section" id="telegram-settings">
      <div className="panel-header">
        <div>
          <h2 style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <TelegramLogo size={20} weight="duotone" color="#0284c7" />
            Telegram Bot 外贸客服
          </h2>
          <p>个人专属配置（仅对你本人有效）：永久免费（$0/月）、30 秒零审核接入，支持海外买家询盘、AI 多语种起草与直发。</p>
        </div>
        <span className={`status-badge ${badgeClass}`}>
          {account?.enabled && !isGuest && !account.lastError ? <CheckCircle size={11} /> : null}
          {account?.lastError ? <WarningCircle size={11} /> : null}
          {badgeLabel}
        </span>
      </div>

      {!canEdit && !isGuest ? (
        <div className="settings-form" role="status">只读角色暂不可修改个人 Telegram Bot 配置，请联系管理员调整成员角色。</div>
      ) : null}

      {accountQuery.isPending ? (
        <div className="settings-form" role="status">正在读取 Telegram Bot 配置…</div>
      ) : accountQuery.isError ? (
        <div className="settings-form" role="alert">读取配置失败：{accountQuery.error.message}</div>
      ) : account ? (
        <TelegramAccountForm
          key={`${account.organizationId}-${account.version}-${account.webhookUrl ?? ''}-${account.botUsername ?? ''}`}
          account={account}
          disabled={!canEdit}
        />
      ) : null}
    </section>
  )
}
