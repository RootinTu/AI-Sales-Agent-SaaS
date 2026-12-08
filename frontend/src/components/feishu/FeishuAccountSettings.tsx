import {
  ChatsCircle,
  Check,
  CheckCircle,
  Copy,
  PlugsConnected,
  WarningCircle,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useState } from 'react'
import {
  getFeishuAccount,
  saveFeishuAccount,
  testFeishuAccount,
  type FeishuAccount,
} from '../../api/feishu-api'
import { useAuth, useIsGuest } from '../../auth/use-auth'

function FeishuAccountForm({ account, disabled }: { account: FeishuAccount; disabled: boolean }) {
  const queryClient = useQueryClient()
  const [appId, setAppId] = useState(account.appId || '')
  const [appSecret, setAppSecret] = useState('')
  const [verificationToken, setVerificationToken] = useState('')
  const [encryptKey, setEncryptKey] = useState('')
  const [apiBaseUrl, setApiBaseUrl] = useState(account.apiBaseUrl || 'https://open.feishu.cn')
  const [enabled, setEnabled] = useState(account.enabled)
  const [copiedWebhook, setCopiedWebhook] = useState(false)

  const webhookCallbackUrl = typeof window !== 'undefined' && window.location.origin.startsWith('https://')
    ? `${window.location.origin}${account.recommendedWebhookPath}`
    : `https://ai.likeasuka.icu${account.recommendedWebhookPath}`

  const saveMutation = useMutation({
    mutationFn: saveFeishuAccount,
    onSuccess: (saved) => {
      queryClient.setQueryData(['feishu-account'], saved)
      setAppId(saved.appId)
      setAppSecret('')
      setVerificationToken('')
      setEncryptKey('')
      setApiBaseUrl(saved.apiBaseUrl)
      setEnabled(saved.enabled)
      testMutation.reset()
    },
  })

  const testMutation = useMutation({
    mutationFn: testFeishuAccount,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['feishu-account'] })
    },
  })

  function handleSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    saveMutation.mutate({
      appId: appId.trim(),
      appSecret: appSecret.trim() || undefined,
      verificationToken: verificationToken.trim() || undefined,
      encryptKey: encryptKey.trim() || undefined,
      apiBaseUrl: apiBaseUrl.trim() || 'https://open.feishu.cn',
      enabled,
      version: account.version,
    })
  }

  async function handleCopyWebhook() {
    try {
      await navigator.clipboard.writeText(webhookCallbackUrl)
      setCopiedWebhook(true)
      window.setTimeout(() => setCopiedWebhook(false), 1800)
    } catch {
      // 忽略剪贴板受限环境
    }
  }

  const busy = disabled || saveMutation.isPending || testMutation.isPending
  const statusText = testMutation.isSuccess
    ? testMutation.data.message
    : testMutation.isError
      ? testMutation.error.message
      : saveMutation.isSuccess
        ? '飞书机器人配置已加密保存。'
        : saveMutation.isError
          ? saveMutation.error.message
          : account.lastError
            ? `最近异常：${account.lastError}`
            : account.botName
              ? `已连接机器人「${account.botName}」（支持国内直连与外部客户群）`
              : '填写飞书开放平台 App ID 与 App Secret，保存并测试连接后，将下方回调地址粘贴到飞书事件订阅。'
  const isError = testMutation.isError || saveMutation.isError || Boolean(account.lastError)

  return (
    <div className="telegram-settings-stack">
      <div className="telegram-guide-strip">
        <div className="telegram-guide-step">
          <strong>1. 飞书开放平台建应用（免费）</strong>
          <span>登录 <code>open.feishu.cn</code> 创建「企业自建应用」，开启「机器人」能力，并开通 <code>im:message</code>、<code>im:message:send_as_bot</code>、<code>im:chat:readonly</code> 权限。</span>
        </div>
        <div className="telegram-guide-step">
          <strong>2. 保存凭据并配事件回调</strong>
          <span>将 <code>App ID</code> / <code>App Secret</code> 与 <code>Verification Token</code> 填到下方保存，再把下方 Webhook 地址填进飞书「事件与回调 → 将事件发送至开发者服务器」。</span>
        </div>
        <div className="telegram-guide-step">
          <strong>3. 订阅消息事件并发布</strong>
          <span>在飞书事件中订阅 <code>im.message.receive_v1</code> 并发布版本；拉机器人进国内客户外部群或直接单聊，即可在左侧「飞书客服」工作台接单。</span>
        </div>
      </div>

      <div className="telegram-bot-link-card">
        <div>
          <span className="telegram-bot-link-eyebrow">飞书事件订阅回调地址（Webhook URL）</span>
          <strong>{webhookCallbackUrl}</strong>
          <small>在飞书开放平台「事件与回调 → 订阅方式」选择「将事件发送至开发者服务器」并粘贴此地址，系统会自动响应 url_verification 挑战校验。</small>
        </div>
        <button
          type="button"
          className="button button-secondary"
          onClick={() => void handleCopyWebhook()}
        >
          {copiedWebhook ? <><Check size={14} />已复制</> : <><Copy size={14} />复制回调地址</>}
        </button>
      </div>

      <form className="settings-form" onSubmit={handleSave}>
        <label>
          <span>飞书 App ID</span>
          <input
            aria-label="飞书 App ID"
            type="text"
            required
            maxLength={128}
            value={appId}
            disabled={busy}
            onChange={(event) => setAppId(event.target.value)}
            placeholder="例如：cli_a6xxxxxxxxxxxx"
          />
          <small>在飞书开放平台「凭证与基础信息」中复制。</small>
        </label>

        <label>
          <span>飞书 App Secret</span>
          <input
            aria-label="飞书 App Secret"
            type="password"
            maxLength={256}
            autoComplete="new-password"
            value={appSecret}
            disabled={busy}
            onChange={(event) => setAppSecret(event.target.value)}
            placeholder={account.hasAppSecret ? '已 AES-GCM 加密保存，留空表示不修改' : '请输入 App Secret'}
          />
          <small>{account.hasAppSecret ? '密钥已加密存储，页面不会明文回显。' : '首次保存必填，数据库仅保存 AES-GCM 密文。'}</small>
        </label>

        <label>
          <span>Verification Token（事件校验令牌）</span>
          <input
            aria-label="飞书 Verification Token"
            type="password"
            maxLength={256}
            autoComplete="new-password"
            value={verificationToken}
            disabled={busy}
            onChange={(event) => setVerificationToken(event.target.value)}
            placeholder={account.hasVerificationToken ? '已保存，留空表示不修改' : '可选，建议粘贴「事件与回调 → 加密策略」中的 Verification Token'}
          />
          <small>建议填写，用于防伪造回调请求；未填则跳过 Token 校验。</small>
        </label>

        <label>
          <span>Encrypt Key（可选加密密钥）</span>
          <input
            aria-label="飞书 Encrypt Key"
            type="password"
            maxLength={256}
            autoComplete="new-password"
            value={encryptKey}
            disabled={busy}
            onChange={(event) => setEncryptKey(event.target.value)}
            placeholder={account.hasEncryptKey ? '已加密保存，留空表示不修改' : '仅在飞书后台开启消息加密时填写'}
          />
          <small>若飞书后台未开启 Encrypt Key 加密，保持留空即可。</small>
        </label>

        <label className="field-span-2">
          <span>开放平台 API 地址（飞书中国版 / Lark 国际版）</span>
          <input
            aria-label="飞书 API 地址"
            type="url"
            required
            maxLength={300}
            value={apiBaseUrl}
            disabled={busy}
            onChange={(event) => setApiBaseUrl(event.target.value)}
            placeholder="https://open.feishu.cn"
          />
          <small>国内飞书默认 <code>https://open.feishu.cn</code>；海外 Lark 国际版请改为 <code>https://open.larksuite.com</code>。</small>
        </label>

        <div className="settings-toggle-row">
          <label>
            <input
              type="checkbox"
              checked={enabled}
              disabled={busy}
              onChange={(event) => setEnabled(event.target.checked)}
            />
            <span>启用飞书客服通道（开启后接收外部群与私聊消息并允许工作台回复）</span>
          </label>
        </div>

        <div className="settings-form-actions">
          <span className={`model-test-result${isError ? ' is-error' : ''}`} role="status">
            {statusText}
          </span>
          <button
            className="button button-secondary"
            type="button"
            disabled={busy || !account.configured}
            onClick={() => testMutation.mutate()}
          >
            <PlugsConnected size={15} />
            {testMutation.isPending ? '正在测试…' : '测试连接（bot/info）'}
          </button>
          <button
            className="button button-primary"
            type="submit"
            disabled={busy || !appId.trim() || (!account.hasAppSecret && !appSecret.trim())}
          >
            {saveMutation.isPending ? '保存中…' : '保存配置'}
          </button>
        </div>
      </form>
    </div>
  )
}

export function FeishuAccountSettings() {
  const isGuest = useIsGuest()
  const session = useAuth()
  const canEdit = !isGuest && ['OWNER', 'ADMIN', 'MANAGER', 'SALES'].includes(session.role)
  const accountQuery = useQuery({
    queryKey: ['feishu-account'],
    queryFn: getFeishuAccount,
  })
  const account = accountQuery.data

  const badgeLabel = accountQuery.isPending
    ? '读取中'
    : isGuest
      ? '演示配置'
      : account?.enabled && account.botName
        ? account.botName
        : account?.enabled
          ? '已开启'
          : account?.configured
            ? '未开启'
            : '待配置'

  const badgeClass = account?.enabled && !isGuest
    ? account.lastError ? 'status-error' : 'status-success'
    : accountQuery.isError
      ? 'status-error'
      : 'status-muted'

  return (
    <section className="surface settings-section" id="feishu-settings">
      <div className="panel-header">
        <div>
          <h2 style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <ChatsCircle size={20} weight="duotone" color="#0d9488" />
            飞书机器人（Feishu / Lark）
          </h2>
          <p>个人专属配置（仅对你本人有效）：国内免翻墙直连、$0 免费版即可接入外部客户群与私聊，支持 AI 查知识库起草与精准引用回复。</p>
        </div>
        <span className={`status-badge ${badgeClass}`}>
          {account?.enabled && !isGuest && !account.lastError ? <CheckCircle size={11} /> : null}
          {account?.lastError ? <WarningCircle size={11} /> : null}
          {badgeLabel}
        </span>
      </div>

      {!canEdit && !isGuest ? (
        <div className="settings-form" role="status">只读角色暂不可修改个人飞书机器人配置，请联系管理员调整成员角色。</div>
      ) : null}

      {accountQuery.isPending ? (
        <div className="settings-form" role="status">正在读取飞书机器人配置…</div>
      ) : accountQuery.isError ? (
        <div className="settings-form" role="alert">读取配置失败：{accountQuery.error.message}</div>
      ) : account ? (
        <FeishuAccountForm
          key={`${account.organizationId}-${account.version}-${account.botName ?? ''}`}
          account={account}
          disabled={!canEdit}
        />
      ) : null}
    </section>
  )
}
