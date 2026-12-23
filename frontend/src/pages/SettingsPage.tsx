import {
  ArrowClockwise,
  ArrowLeft,
  ArrowRight,
  Buildings,
  ChatsCircle,
  CheckCircle,
  ClockCounterClockwise,
  Desktop,
  EnvelopeOpen,
  PaperPlaneTilt,
  ShieldCheck,
  Sparkle,
  TelegramLogo,
  UsersThree,
  WarningCircle,
} from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useEffect, useState } from 'react'
import { Link, useInRouterContext, useLocation, useNavigate } from 'react-router'
import {
  getAiModelStatus,
  saveAgentModelConfiguration,
  saveAiModelConfiguration,
  syncAgentModels,
  testAgentModelConnection,
  testAiModelConnection,
  type AiModelProvider,
  type AiModelStatus,
} from '../api/ai-settings-api'
import { getEmailSettingsStatus, saveEmailSettings, testEmailSettingsConnection, type EmailSettingsStatus } from '../api/email-settings-api'
import { getFeishuAccount } from '../api/feishu-api'
import { getMailAccount } from '../api/mail-api'
import { isDesktopClient } from '../api/mcp-chat-api'
import { getSystemHealth } from '../api/system-api'
import { getTelegramAccount } from '../api/telegram-api'
import { useAuth, useIsGuest } from '../auth/use-auth'
import { formatAfpValue } from '../components/assistant/agent-model-catalog'
import { formatCompactNumber } from '../components/assistant/assistant-session'
import { FeishuAccountSettings } from '../components/feishu/FeishuAccountSettings'
import { SelectField } from '../components/forms/SelectField'
import { MailAccountSettings } from '../components/mail/MailAccountSettings'
import { CustomerServiceLockedView } from '../components/messaging/CustomerServiceGate'
import { useCustomerServiceAccess } from '../components/messaging/use-customer-service-access'
import { TelegramAccountSettings } from '../components/telegram/TelegramAccountSettings'
import { getDesktopControlPolicy } from '../desktop/desktop-control-bridge'
import { DesktopControlSettings } from '../desktop/DesktopControlSettings'
import './settings-hub.css'

export type SettingsSection = 'hub' | 'model' | 'email' | 'mailbox' | 'telegram' | 'feishu' | 'desktop'

interface AiModelSettingsFormProps {
  status?: AiModelStatus
  isGuest: boolean
}

const MODEL_PROVIDER_OPTIONS: Array<{ value: AiModelProvider; label: string }> = [
  { value: 'QWEN', label: '通义千问（百炼）' },
  { value: 'VOLCENGINE_ARK', label: '火山引擎（方舟 Agent Plan）' },
  { value: 'OPENAI_COMPATIBLE', label: '其他 OpenAI 兼容接口' },
]

const PROVIDER_DEFAULT_BASE_URLS: Record<AiModelProvider, string> = {
  QWEN: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
  VOLCENGINE_ARK: 'https://ark.cn-beijing.volces.com/api/plan/v3',
  OPENAI_COMPATIBLE: 'https://api.openai.com/v1',
}

const PROVIDER_LABELS: Record<string, string> = {
  QWEN: '通义千问（百炼）',
  VOLCENGINE_ARK: '火山引擎（方舟 Agent Plan）',
  OPENAI_COMPATIBLE: 'OpenAI 兼容',
}

const SUBPAGE_TABS: Array<{ key: Exclude<SettingsSection, 'hub'>; label: string }> = [
  { key: 'model', label: 'AI 模型' },
  { key: 'email', label: '发件邮箱' },
  { key: 'mailbox', label: '邮件回复接收' },
  { key: 'telegram', label: 'Telegram Bot' },
  { key: 'feishu', label: '飞书机器人' },
  { key: 'desktop', label: '本机电脑操作' },
]

function parseSectionFromLocation(search: string, hash: string): SettingsSection {
  const params = new URLSearchParams(search)
  const fromQuery = params.get('section')
  if (
    fromQuery === 'model'
    || fromQuery === 'email'
    || fromQuery === 'mailbox'
    || fromQuery === 'telegram'
    || fromQuery === 'feishu'
    || fromQuery === 'desktop'
  ) {
    return fromQuery
  }
  const normalizedHash = hash.replace(/^#/, '')
  if (normalizedHash === 'model') return 'model'
  if (normalizedHash === 'email-settings') return 'email'
  if (normalizedHash === 'mailbox-settings') return 'mailbox'
  if (normalizedHash === 'telegram-settings') return 'telegram'
  if (normalizedHash === 'feishu-settings') return 'feishu'
  if (normalizedHash === 'desktop-settings') return 'desktop'
  return 'hub'
}

function RouterSettingsPage() {
  const location = useLocation()
  const navigate = useNavigate()
  const section = parseSectionFromLocation(location.search, location.hash)
  const setSection = (next: SettingsSection) => {
    if (next === 'hub') {
      void navigate('/app/settings')
    } else {
      void navigate(`/app/settings?section=${next}`)
    }
  }
  return <SettingsPageView section={section} setSection={setSection} inRouter />
}

function StandaloneSettingsPage() {
  const [section, setSection] = useState<SettingsSection>(() => (
    typeof window !== 'undefined'
      ? parseSectionFromLocation(window.location.search, window.location.hash)
      : 'hub'
  ))
  return <SettingsPageView section={section} setSection={setSection} inRouter={false} />
}

export function SettingsPage() {
  const inRouter = useInRouterContext()
  return inRouter ? <RouterSettingsPage /> : <StandaloneSettingsPage />
}

function DefaultAiModelForm({ status, isGuest }: AiModelSettingsFormProps) {
  const queryClient = useQueryClient()
  const [provider, setProvider] = useState<AiModelProvider>(status?.provider ?? 'QWEN')
  const [model, setModel] = useState(status?.model ?? 'qwen-plus')
  const [embeddingModel, setEmbeddingModel] = useState(status?.embeddingModel ?? 'qwen3.7-text-embedding-flash')
  const [baseUrl, setBaseUrl] = useState(status?.baseUrl ?? PROVIDER_DEFAULT_BASE_URLS.QWEN)
  const [apiKey, setApiKey] = useState('')

  const modelTest = useMutation({ mutationFn: testAiModelConnection })
  const modelSave = useMutation({
    mutationFn: saveAiModelConfiguration,
    onSuccess: (savedStatus) => {
      queryClient.setQueryData(['ai-model-status'], savedStatus)
      if (savedStatus.embeddingModel) setEmbeddingModel(savedStatus.embeddingModel)
      setApiKey('')
      modelTest.reset()
    },
  })

  function handleProviderChange(nextValue: string) {
    const next = nextValue as AiModelProvider
    const prevDefault = PROVIDER_DEFAULT_BASE_URLS[provider]
    setProvider(next)
    if (!baseUrl.trim() || baseUrl.trim() === prevDefault) {
      setBaseUrl(PROVIDER_DEFAULT_BASE_URLS[next])
    }
  }

  function saveDefaultModel(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    modelSave.mutate({
      provider,
      model: model.trim(),
      embeddingModel: embeddingModel.trim() || undefined,
      baseUrl: baseUrl.trim(),
      apiKey: apiKey.trim() || undefined,
    })
  }

  return (
    <form className="settings-form" onSubmit={saveDefaultModel}>
      <div className="settings-field"><span>模型提供商</span><SelectField value={provider} onChange={handleProviderChange} ariaLabel="模型提供商" disabled={isGuest || modelSave.isPending} options={MODEL_PROVIDER_OPTIONS} /><small>用于 MCP 轻辅助模式、企业知识库问答与聊天分析。</small></div>
      <label><span>模型名称</span><input aria-label="模型名称" type="text" required maxLength={120} value={model} disabled={isGuest || modelSave.isPending} onChange={(event) => setModel(event.target.value)} placeholder="例如：qwen4-max 或 qwen3.7-plus" /><small>保存后立即用于新的模型调用，无需重启服务。</small></label>
      <label><span>向量模型（Embedding）</span><input aria-label="向量模型" type="text" maxLength={120} value={embeddingModel} disabled={isGuest || modelSave.isPending} onChange={(event) => setEmbeddingModel(event.target.value)} placeholder="默认：qwen3.7-text-embedding-flash" /><small>{status?.agent?.ready && status.agent.embeddingModel ? `已启用火山方舟 Agent 通道，知识库向量化与检索默认优先走豆包 ${status.agent.embeddingModel}（0.5x AFP，不扣百炼向量额度）；旧文档可在知识库页点击「补齐向量索引」一键迁移。` : '用于企业知识库语义检索，复用上方 API Key 与地址；留空使用系统默认（1024 维）。'}</small></label>
      <label><span>API Key</span><input aria-label="API Key" type="password" maxLength={500} autoComplete="new-password" value={apiKey} disabled={isGuest || modelSave.isPending} onChange={(event) => setApiKey(event.target.value)} placeholder={status?.apiKeyConfigured ? '已加密保存，留空表示不修改' : '请输入百炼 API Key'} /><small>{status?.apiKeyConfigured ? '密钥已加密保存，页面不会读取或回显原文。' : '首次保存必须输入 Key，数据库只保存 AES-GCM 密文。'}</small></label>
      <label className="field-span-2"><span>API 地址</span><input aria-label="API 地址" type="url" required maxLength={500} value={baseUrl} disabled={isGuest || modelSave.isPending} onChange={(event) => setBaseUrl(event.target.value)} /><small>仅接受 HTTPS 地址，默认使用百炼中国大陆兼容端点。</small></label>
      <div className="settings-form-actions">
        <span className={`model-test-result${modelTest.isError || modelSave.isError ? ' is-error' : ''}`} role="status">
          {modelTest.isSuccess
            ? `连接成功 · ${modelTest.data.latencyMs} ms · ${modelTest.data.responsePreview}`
            : modelTest.isError
              ? modelTest.error.message
              : modelSave.isSuccess
                ? '默认 AI 模型配置已加密保存。'
                : modelSave.isError
                  ? modelSave.error.message
                  : '请先保存默认模型配置，再测试连接。测试会产生一次极少量模型调用。'}
        </span>
        <button className="button button-secondary" type="button" disabled={isGuest || !status?.apiKeyConfigured || modelTest.isPending || modelSave.isPending} title={isGuest ? '游客模式不能调用模型' : undefined} onClick={() => modelTest.mutate()}>{modelTest.isPending ? '正在连接…' : '测试连接'}</button>
        <button className="button button-primary" type="submit" disabled={isGuest || modelSave.isPending || !model.trim() || !baseUrl.trim() || (!status?.apiKeyConfigured && !apiKey.trim())}>{modelSave.isPending ? '保存中…' : '保存默认模型'}</button>
      </div>
    </form>
  )
}

function AgentAiModelForm({ status, isGuest }: AiModelSettingsFormProps) {
  const queryClient = useQueryClient()
  const initialAgentEnabled = Boolean(status?.agent?.enabled)
  const [agentEnabled, setAgentEnabled] = useState(initialAgentEnabled)
  const [agentProvider, setAgentProvider] = useState<AiModelProvider>(status?.agent?.provider ?? 'VOLCENGINE_ARK')
  const [agentModel, setAgentModel] = useState(status?.agent?.model ?? '')
  const [agentBaseUrl, setAgentBaseUrl] = useState(status?.agent?.baseUrl ?? PROVIDER_DEFAULT_BASE_URLS.VOLCENGINE_ARK)
  const [agentApiKey, setAgentApiKey] = useState('')
  const [agentAccessKey, setAgentAccessKey] = useState('')
  const [agentSecretKey, setAgentSecretKey] = useState('')

  const agentTest = useMutation({ mutationFn: testAgentModelConnection })
  const agentModelSync = useMutation({
    mutationFn: syncAgentModels,
    onSuccess: (result) => {
      queryClient.setQueryData(['ai-model-status'], result.status)
    },
  })
  const agentSave = useMutation({
    mutationFn: saveAgentModelConfiguration,
    onSuccess: (savedStatus) => {
      queryClient.setQueryData(['ai-model-status'], savedStatus)
      setAgentEnabled(Boolean(savedStatus.agent?.enabled))
      if (savedStatus.agent?.provider) setAgentProvider(savedStatus.agent.provider)
      if (savedStatus.agent?.model !== undefined) setAgentModel(savedStatus.agent.model)
      if (savedStatus.agent?.baseUrl) setAgentBaseUrl(savedStatus.agent.baseUrl)
      setAgentApiKey('')
      setAgentAccessKey('')
      setAgentSecretKey('')
      agentTest.reset()
      agentModelSync.reset()
    },
  })

  function handleAgentProviderChange(nextValue: string) {
    const next = nextValue as AiModelProvider
    const prevDefault = PROVIDER_DEFAULT_BASE_URLS[agentProvider]
    setAgentProvider(next)
    if (!agentBaseUrl.trim() || agentBaseUrl.trim() === prevDefault) {
      setAgentBaseUrl(PROVIDER_DEFAULT_BASE_URLS[next])
    }
  }

  function saveAgentModel(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!agentEnabled) {
      agentSave.mutate({ enabled: false })
      return
    }
    agentSave.mutate({
      enabled: true,
      provider: agentProvider,
      model: agentModel.trim(),
      baseUrl: agentBaseUrl.trim(),
      apiKey: agentApiKey.trim() || undefined,
      accessKey: agentAccessKey.trim() || undefined,
      secretKey: agentSecretKey.trim() || undefined,
    })
  }

  const canSaveAgent = agentEnabled
    ? Boolean(agentModel.trim())
      && Boolean(agentBaseUrl.trim())
      && (Boolean(status?.agent?.apiKeyConfigured) || Boolean(agentApiKey.trim()))
    : initialAgentEnabled

  const statusText = agentModelSync.isSuccess
    ? `已自动同步 ${agentModelSync.data.syncedCount} 个可用模型`
    : agentModelSync.isError
      ? agentModelSync.error.message
      : agentTest.isSuccess
        ? `Agent 连接成功 · ${agentTest.data.model} · ${agentTest.data.latencyMs} ms`
        : agentTest.isError
          ? agentTest.error.message
          : agentSave.isSuccess
            ? (agentEnabled ? '自主 Agent 模型配置已加密保存。' : '已关闭独立通道，自主 Agent 将沿用默认模型。')
            : agentSave.isError
              ? agentSave.error.message
              : status?.agent?.ready
                ? `当前独立通道已就绪：${PROVIDER_LABELS[status.agent.provider] ?? status.agent.provider} / ${status.agent.model}${status.agent.availableModels?.length ? `（已加载 ${status.agent.availableModels.length} 个模型）` : ''}`
                : agentEnabled
                  ? '可独立保存自主 Agent 专用通道，无需先填写默认模型；保存后可同步模型列表或测试连接。'
                  : '开启上方开关即可单独配置火山引擎方舟 Agent Plan 或其他自主 Agent 通道。'

  return (
    <form className="settings-form" onSubmit={saveAgentModel}>
      <div className="settings-subpanel-header field-span-2">
        <div>
          <p>开启后，自主 Agent 空间的多步规划与总结将走独立套餐通道（如火山引擎方舟 Agent Plan），与上方默认模型分开保存、互不影响。</p>
        </div>
        <label className="settings-inline-switch">
          <input aria-label="启用自主 Agent 专用模型" type="checkbox" checked={agentEnabled} disabled={isGuest || agentSave.isPending} onChange={(event) => setAgentEnabled(event.target.checked)} />
          <span>{agentEnabled ? '已启用独立通道' : '沿用默认模型'}</span>
        </label>
      </div>

      {agentEnabled && (
        <>
          <div className="settings-field"><span>Agent 提供商</span><SelectField value={agentProvider} onChange={handleAgentProviderChange} ariaLabel="Agent 提供商" disabled={isGuest || agentSave.isPending} options={MODEL_PROVIDER_OPTIONS} /><small>火山引擎方舟 Agent Plan 请使用专属 /api/plan/v3 端点与专属 API Key。</small></div>
          <label><span>Agent 模型名称</span><input aria-label="Agent 模型名称" type="text" required maxLength={120} value={agentModel} disabled={isGuest || agentSave.isPending} onChange={(event) => setAgentModel(event.target.value)} placeholder="推荐默认：doubao-seed-2.1-pro（进阶 2.5x）" /><small>推荐主模型 doubao-seed-2.1-pro（2.5x），极速档可选 doubao-seed-2.0-mini（0.25x），标准档可选 doubao-seed-2.1-lite（0.5x）。</small></label>
          <label><span>Agent API Key</span><input aria-label="Agent API Key" type="password" maxLength={500} autoComplete="new-password" value={agentApiKey} disabled={isGuest || agentSave.isPending} onChange={(event) => setAgentApiKey(event.target.value)} placeholder={status?.agent?.apiKeyConfigured ? '已加密保存，留空表示不修改' : '请输入 Agent Plan 专属 API Key'} /><small>{status?.agent?.apiKeyConfigured ? '密钥已加密保存，留空不覆盖。' : '数据库仅保存 AES-GCM 密文，与默认通道密钥隔离。'}</small></label>
          <label><span>Agent API 地址</span><input aria-label="Agent API 地址" type="url" required maxLength={500} value={agentBaseUrl} disabled={isGuest || agentSave.isPending} onChange={(event) => setAgentBaseUrl(event.target.value)} placeholder="https://ark.cn-beijing.volces.com/api/plan/v3" /><small>仅接受 HTTPS 地址；火山方舟 Agent Plan 勿填按量端点 /api/v3。</small></label>
          {agentProvider === 'VOLCENGINE_ARK' ? (
            <>
              <label>
                <span>火山引擎 AccessKey ID（AK）</span>
                <input
                  aria-label="火山引擎 AccessKey ID"
                  type="password"
                  maxLength={500}
                  autoComplete="new-password"
                  value={agentAccessKey}
                  disabled={isGuest || agentSave.isPending}
                  onChange={(event) => setAgentAccessKey(event.target.value)}
                  placeholder={status?.agent?.controlPlaneCredentialsConfigured ? '已加密保存，留空表示不修改' : '用于控制面自动拉取方舟模型列表'}
                />
                <small>火山引擎控制台「访问控制 → API 密钥」获取，需具备方舟只读权限（ArkReadOnlyAccess）。</small>
              </label>
              <label>
                <span>火山引擎 SecretAccessKey（SK）</span>
                <input
                  aria-label="火山引擎 SecretAccessKey"
                  type="password"
                  maxLength={500}
                  autoComplete="new-password"
                  value={agentSecretKey}
                  disabled={isGuest || agentSave.isPending}
                  onChange={(event) => setAgentSecretKey(event.target.value)}
                  placeholder={status?.agent?.controlPlaneCredentialsConfigured ? '已加密保存，留空表示不修改' : '请输入火山引擎 SecretAccessKey'}
                />
                <small>仅用于 Signature V4 签名调用 ListArkAgentPlanModel，数据库只保存 AES-GCM 密文。</small>
              </label>
            </>
          ) : null}
        </>
      )}

      <div className="settings-form-actions">
        <span className={`model-test-result${agentTest.isError || agentModelSync.isError || agentSave.isError ? ' is-error' : ''}`} role="status">
          {statusText}
        </span>
        {agentEnabled && (
          <>
            <button
              className="button button-secondary"
              type="button"
              disabled={
                isGuest
                || !status?.agent?.ready
                || (status?.agent?.provider === 'VOLCENGINE_ARK' && !status?.agent?.controlPlaneCredentialsConfigured)
                || agentModelSync.isPending
                || agentSave.isPending
              }
              title={
                status?.agent?.provider === 'VOLCENGINE_ARK' && !status?.agent?.controlPlaneCredentialsConfigured
                  ? '请先填写并保存火山引擎 AK/SK'
                  : undefined
              }
              onClick={() => agentModelSync.mutate()}
            >
              {agentModelSync.isPending ? '正在同步模型…' : '同步模型列表'}
            </button>
            <button className="button button-secondary" type="button" disabled={isGuest || !status?.agent?.ready || agentTest.isPending || agentSave.isPending} onClick={() => agentTest.mutate()}>
              {agentTest.isPending ? '正在测试 Agent…' : '测试 Agent 连接'}
            </button>
          </>
        )}
        <button className="button button-primary" type="submit" disabled={isGuest || agentSave.isPending || !canSaveAgent}>
          {agentSave.isPending ? '保存中…' : '保存 Agent 配置'}
        </button>
      </div>
    </form>
  )
}

function ModelUsageSummaryCard({ status }: { status?: AiModelStatus }) {
  const usageModels = status?.usage?.models ?? []
  if (usageModels.length === 0) return null
  return (
    <section className="surface settings-section">
      <div className="panel-header">
        <div>
          <h2>按模型用量统计</h2>
          <p>基于本系统记录的成功模型调用汇总（用于核对各平台免费额度或套餐消耗）。</p>
        </div>
      </div>
      <div className="settings-usage-table-wrap">
        <table className="settings-usage-table">
          <thead>
            <tr>
              <th>提供商</th>
              <th>模型</th>
              <th>成功调用</th>
              <th>输入 Token</th>
              <th>输出 Token</th>
              <th>总用量</th>
              <th>估算 AFP</th>
            </tr>
          </thead>
          <tbody>
            {usageModels.map((item) => (
              <tr key={`${item.provider}:${item.model}`}>
                <td>{PROVIDER_LABELS[item.provider] ?? item.provider}</td>
                <td><code>{item.model}</code></td>
                <td>{item.successfulCalls.toLocaleString()}</td>
                <td>{item.inputTokens.toLocaleString()}</td>
                <td>{item.outputTokens.toLocaleString()}</td>
                <td><strong>{item.totalTokens.toLocaleString()}</strong></td>
                <td>{item.estimatedAfp != null && item.provider === 'VOLCENGINE_ARK' ? `${formatAfpValue(item.estimatedAfp)} AFP` : '—'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
}

interface EmailSettingsFormProps {
  status?: EmailSettingsStatus
  isGuest: boolean
}

function EmailSettingsForm({ status, isGuest }: EmailSettingsFormProps) {
  const queryClient = useQueryClient()
  const [host, setHost] = useState(status?.host ?? 'smtp.example.com')
  const [port, setPort] = useState(String(status?.port ?? 587))
  const [username, setUsername] = useState(status?.username ?? '')
  const [password, setPassword] = useState('')
  const [fromAddress, setFromAddress] = useState(status?.fromAddress ?? status?.username ?? '')
  const [smtpAuth, setSmtpAuth] = useState(status?.smtpAuth ?? true)
  const [starttlsEnabled, setStarttlsEnabled] = useState(status?.starttlsEnabled ?? true)
  const [starttlsRequired, setStarttlsRequired] = useState(status?.starttlsRequired ?? false)
  const emailTest = useMutation({ mutationFn: testEmailSettingsConnection })
  const emailSave = useMutation({
    mutationFn: saveEmailSettings,
    onSuccess: (savedStatus) => {
      queryClient.setQueryData(['email-settings-status'], savedStatus)
      setPassword('')
      emailTest.reset()
    },
  })

  function saveEmail(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    emailSave.mutate({
      host: host.trim(),
      port: Number(port),
      username: username.trim() || undefined,
      password: password.trim() || undefined,
      fromAddress: fromAddress.trim(),
      smtpAuth,
      starttlsEnabled,
      starttlsRequired,
    })
  }

  const statusText = emailTest.isSuccess
    ? `${emailTest.data.message} · ${emailTest.data.latencyMs} ms`
    : emailTest.isError
      ? emailTest.error.message
      : emailSave.isSuccess
        ? '发件邮箱配置已加密保存。'
        : emailSave.isError
          ? emailSave.error.message
          : status?.status === 'ENV_FALLBACK'
            ? '当前使用服务器环境变量兜底，保存后会优先使用页面配置。'
            : '请保存配置后测试连接；密码或授权码只保存密文。'

  return (
    <form className="settings-form" onSubmit={saveEmail}>
      <label><span>SMTP 服务器</span><input aria-label="SMTP 服务器" type="text" required maxLength={255} value={host} disabled={isGuest || emailSave.isPending} onChange={(event) => setHost(event.target.value)} placeholder="smtp.example.com" /></label>
      <label><span>端口</span><input aria-label="SMTP 端口" type="number" required min={1} max={65535} value={port} disabled={isGuest || emailSave.isPending} onChange={(event) => setPort(event.target.value)} placeholder="587" /></label>
      <label><span>账号</span><input aria-label="SMTP 账号" type="email" maxLength={320} value={username} disabled={isGuest || emailSave.isPending} onChange={(event) => setUsername(event.target.value)} placeholder="notifications@example.com" /></label>
      <label><span>密码/授权码</span><input aria-label="SMTP 密码或授权码" type="password" maxLength={500} autoComplete="new-password" value={password} disabled={isGuest || emailSave.isPending} onChange={(event) => setPassword(event.target.value)} placeholder={status?.passwordConfigured ? '已加密保存，留空表示不修改' : '请输入 SMTP 授权码'} /><small>{status?.passwordConfigured ? '页面不会读取或回显原文。' : '常见邮箱需要使用 SMTP 授权码，不是登录密码。'}</small></label>
      <label className="field-span-2"><span>发件人</span><input aria-label="发件人邮箱" type="email" required maxLength={320} value={fromAddress} disabled={isGuest || emailSave.isPending} onChange={(event) => setFromAddress(event.target.value)} placeholder="notifications@example.com" /></label>
      <div className="settings-toggle-row"><label><input type="checkbox" checked={smtpAuth} disabled={isGuest || emailSave.isPending} onChange={(event) => setSmtpAuth(event.target.checked)} /><span>SMTP 认证</span></label><label><input type="checkbox" checked={starttlsEnabled} disabled={isGuest || emailSave.isPending} onChange={(event) => setStarttlsEnabled(event.target.checked)} /><span>启用 STARTTLS</span></label><label><input type="checkbox" checked={starttlsRequired} disabled={isGuest || emailSave.isPending} onChange={(event) => setStarttlsRequired(event.target.checked)} /><span>要求 STARTTLS</span></label></div>
      <div className="settings-form-actions">
        <span className={`model-test-result${emailTest.isError || emailSave.isError ? ' is-error' : ''}`} role="status">{statusText}</span>
        <button className="button button-secondary" type="button" disabled={isGuest || !status?.ready || emailTest.isPending || emailSave.isPending} title={isGuest ? '游客模式不能测试邮箱' : undefined} onClick={() => emailTest.mutate()}>{emailTest.isPending ? '正在连接…' : '测试连接'}</button>
        <button className="button button-primary" type="submit" disabled={isGuest || emailSave.isPending || !host.trim() || !port.trim() || !fromAddress.trim() || (smtpAuth && !status?.passwordConfigured && !password.trim())}>{emailSave.isPending ? '保存中…' : '保存配置'}</button>
      </div>
    </form>
  )
}

function SettingsPageView({
  section,
  setSection,
  inRouter,
}: {
  section: SettingsSection
  setSection: (next: SettingsSection) => void
  inRouter: boolean
}) {
  const isGuest = useIsGuest()
  const session = useAuth()
  const csAccess = useCustomerServiceAccess()

  useEffect(() => {
    if (typeof document !== 'undefined') {
      const main = document.querySelector('.app-main')
      if (main) main.scrollTop = 0
    }
    if (typeof window !== 'undefined' && typeof window.scrollTo === 'function') {
      window.scrollTo({ top: 0 })
    }
  }, [section])

  const healthQuery = useQuery({ queryKey: ['system-health'], queryFn: getSystemHealth })
  const modelQuery = useQuery({ queryKey: ['ai-model-status'], queryFn: getAiModelStatus })
  const emailQuery = useQuery({ queryKey: ['email-settings-status'], queryFn: getEmailSettingsStatus })
  const mailAccountQuery = useQuery({ queryKey: ['mail-account'], queryFn: getMailAccount })
  const telegramQuery = useQuery({ queryKey: ['telegram-account'], queryFn: getTelegramAccount, enabled: csAccess.available })
  const feishuQuery = useQuery({ queryKey: ['feishu-account'], queryFn: getFeishuAccount, enabled: csAccess.available })
  const desktopPolicyQuery = useQuery({
    queryKey: ['desktop-control-policy', session.memberId],
    queryFn: getDesktopControlPolicy,
    enabled: !isGuest && isDesktopClient(),
  })

  const modelStatus = modelQuery.data
  const emailStatus = emailQuery.data
  const mailAccount = mailAccountQuery.data
  const telegramAccount = telegramQuery.data
  const feishuAccount = feishuQuery.data

  const defaultModelStatusLabel = modelQuery.isPending
    ? '检查中'
    : modelStatus?.ready
      ? '已就绪'
      : modelStatus?.apiKeyConfigured
        ? '主密钥不可用'
        : '待配置'

  const agentModelStatusLabel = modelQuery.isPending
    ? '检查中'
    : modelStatus?.agent?.ready
      ? '已就绪'
      : modelStatus?.agent?.apiKeyConfigured
        ? '主密钥不可用'
        : '未启用（沿用默认）'

  const anyModelReady = Boolean(modelStatus?.ready || modelStatus?.agent?.ready)
  const hubModelStatusLabel = modelQuery.isPending
    ? '检查中'
    : modelStatus?.ready && modelStatus?.agent?.ready
      ? '双通道已就绪'
      : modelStatus?.ready
        ? '已就绪'
        : modelStatus?.agent?.ready
          ? 'Agent 已就绪'
          : (modelStatus?.apiKeyConfigured || modelStatus?.agent?.apiKeyConfigured)
            ? '主密钥不可用'
            : '待配置'

  const emailStatusLabel = emailQuery.isPending
    ? '检查中'
    : emailStatus?.ready
      ? emailStatus.status === 'ENV_FALLBACK' ? '使用服务器配置' : '已就绪'
      : emailStatus?.passwordConfigured
        ? '主密钥不可用'
        : '待配置'

  const mailAccountStatusLabel = mailAccountQuery.isPending
    ? '检查中'
    : isGuest
      ? '演示配置'
      : mailAccount?.enabled
        ? '同步已开启'
        : mailAccount?.passwordConfigured
          ? '同步未开启'
          : '待配置'

  const telegramStatusLabel = csAccess.isLocked
    ? '未开通'
    : telegramQuery.isPending
      ? '检查中'
      : telegramAccount?.enabled
        ? telegramAccount.lastError
          ? '连接异常'
          : telegramAccount.webhookUrl
            ? 'Webhook 在线'
            : telegramAccount.pollingEnabled
              ? '轮询已开启'
              : '已开启'
        : telegramAccount?.hasBotToken
          ? '未开启'
          : '待配置'

  const telegramBadgeClass = csAccess.isLocked
    ? 'status-muted'
    : telegramAccount?.enabled && !isGuest
      ? telegramAccount.lastError
        ? 'status-error'
        : 'status-success'
      : telegramQuery.isError
        ? 'status-error'
        : 'status-muted'

  const feishuStatusLabel = csAccess.isLocked
    ? '未开通'
    : feishuQuery.isPending
      ? '检查中'
      : feishuAccount?.enabled
        ? feishuAccount.lastError
          ? '连接异常'
          : 'Webhook 在线'
        : feishuAccount?.configured
          ? '未开启'
          : '待配置'

  const feishuBadgeClass = csAccess.isLocked
    ? 'status-muted'
    : feishuAccount?.enabled && !isGuest
      ? feishuAccount.lastError
        ? 'status-error'
        : 'status-success'
      : feishuQuery.isError
        ? 'status-error'
        : 'status-muted'

  const isAdmin = ['OWNER', 'ADMIN'].includes(session.role)

  return (
    <section className="module-page settings-page settings-hub-page">
      <header className="page-heading module-heading">
        <div>
          <p className="eyebrow">工作区配置</p>
          <h1>设置</h1>
          <p>{section === 'hub' ? '按模块管理 AI 模型、邮件收发、Telegram 外贸客服与飞书国内客服机器人，点击卡片进入专属配置页。' : '修改后实时生效，敏感密钥均采用 AES-GCM 密文存储。'}</p>
        </div>
        <div className="settings-health-pill" aria-label="后端服务状态">
          <span className="settings-health-pill-info">
            <i className={`settings-health-dot${healthQuery.isSuccess ? ' is-up' : healthQuery.isError ? ' is-down' : ''}`} />
            <span>
              后端 API · {healthQuery.isPending ? '检查中' : healthQuery.isSuccess ? '已连接' : '连接异常'}
            </span>
          </span>
          <button
            className="settings-health-refresh"
            type="button"
            onClick={() => void healthQuery.refetch()}
          >
            <ArrowClockwise size={12} />重新检查
          </button>
        </div>
      </header>

      {section === 'hub' ? (
        <div className="settings-content">
          <section className="settings-hub-block" aria-label="个人专属配置">
            <div className="settings-hub-block-head">
              <h2>个人专属配置</h2>
              <p>以下通道与模型配置绑定你的个人账号，切换团队时自动跟随保留，成员之间互不覆盖</p>
            </div>

            <div className="settings-hub-grid">
              <button
                type="button"
                id="model"
                className="settings-hub-card"
                onClick={() => setSection('model')}
              >
                <div className="settings-hub-card-top">
                  <div className="settings-hub-card-title">
                    <span className="settings-hub-icon tone-ai"><Sparkle size={20} weight="duotone" /></span>
                    <div>
                      <h3 style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                        AI 模型与自主 Agent
                        <span className="settings-scope-badge is-personal">个人配置</span>
                      </h3>
                      <p>默认主模型、知识库向量模型与方舟 Agent Plan 独立通道</p>
                    </div>
                  </div>
                  <span className={`status-badge ${anyModelReady ? 'status-success' : modelQuery.isError ? 'status-error' : 'status-muted'}`}>
                    {anyModelReady ? <CheckCircle size={11} /> : null}{hubModelStatusLabel}
                  </span>
                </div>
                <div className="settings-hub-meta">
                  <div>
                    <span>默认主模型</span>
                    <strong>{modelStatus?.apiKeyConfigured ? modelStatus.model : '未配置'}</strong>
                  </div>
                  <div>
                    <span>自主 Agent 模型</span>
                    <strong>
                      {modelStatus?.agent?.enabled
                        ? (modelStatus.agent.model || '已启用独立通道')
                        : '沿用默认模型'}
                    </strong>
                  </div>
                </div>
                <div className="settings-hub-card-foot">
                  <span>
                    {modelStatus?.usage
                      ? `累计用量 ${formatCompactNumber(modelStatus.usage.totalTokens)} Token · ${modelStatus.usage.successfulCalls} 次调用`
                      : '配置个人 API Key 后支持一键测试连接'}
                  </span>
                  <span className="settings-hub-card-cta">进入配置 <ArrowRight size={13} /></span>
                </div>
              </button>

              <button
                type="button"
                id="mailbox-settings"
                className="settings-hub-card"
                onClick={() => setSection('mailbox')}
              >
                <div className="settings-hub-card-top">
                  <div className="settings-hub-card-title">
                    <span className="settings-hub-icon tone-imap"><EnvelopeOpen size={20} weight="duotone" /></span>
                    <div>
                      <h3 style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                        邮件回复接收（IMAP）
                        <span className="settings-scope-badge is-personal">个人配置</span>
                      </h3>
                      <p>绑定你本人的收件箱，自动同步客户回信并生成跟进待办</p>
                    </div>
                  </div>
                  <span className={`status-badge ${mailAccount?.enabled && !isGuest ? 'status-success' : mailAccountQuery.isError ? 'status-error' : 'status-muted'}`}>
                    {mailAccount?.enabled && !isGuest ? <CheckCircle size={11} /> : null}{mailAccountStatusLabel}
                  </span>
                </div>
                <div className="settings-hub-meta">
                  <div>
                    <span>IMAP 服务器</span>
                    <strong>{mailAccount?.host ? `${mailAccount.host}:${mailAccount.port}` : '未配置'}</strong>
                  </div>
                  <div>
                    <span>个人收信账号</span>
                    <strong>{mailAccount?.username || '未配置'}</strong>
                  </div>
                </div>
                <div className="settings-hub-card-foot">
                  <span className={mailAccount?.lastError ? 'settings-hub-card-error' : undefined}>
                    {mailAccount?.lastError
                      ? mailAccount.lastError
                      : mailAccount?.lastSyncAt
                        ? `最近同步：${formatShortTime(mailAccount.lastSyncAt)}`
                        : '个人独立收信箱，成员间互不干扰'}
                  </span>
                  <span className="settings-hub-card-cta">进入配置 <ArrowRight size={13} /></span>
                </div>
              </button>

              <button
                type="button"
                id="telegram-settings"
                className="settings-hub-card"
                onClick={() => setSection('telegram')}
              >
                <div className="settings-hub-card-top">
                  <div className="settings-hub-card-title">
                    <span className="settings-hub-icon tone-telegram"><TelegramLogo size={20} weight="duotone" /></span>
                    <div>
                      <h3 style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                        Telegram Bot 外贸客服
                        <span className="settings-scope-badge is-personal">个人配置</span>
                      </h3>
                      <p>绑定你自己的外贸 Bot，接待海外买家询盘并 AI 起草直发</p>
                    </div>
                  </div>
                  <span className={`status-badge ${telegramBadgeClass}`}>
                    {!csAccess.isLocked && telegramAccount?.enabled && !isGuest && !telegramAccount.lastError ? <CheckCircle size={11} /> : !csAccess.isLocked && telegramAccount?.lastError ? <WarningCircle size={11} /> : null}
                    {telegramStatusLabel}
                  </span>
                </div>
                <div className="settings-hub-meta">
                  <div>
                    <span>个人机器人</span>
                    <strong>{csAccess.isLocked ? '仅企业 SVIP 可用' : (telegramAccount?.botUsername ? `@${telegramAccount.botUsername}` : '未绑定')}</strong>
                  </div>
                  <div>
                    <span>收信模式</span>
                    <strong>
                      {csAccess.isLocked
                        ? 'Webhook / 轮询'
                        : telegramAccount?.webhookUrl
                          ? 'Webhook 实时推送'
                          : telegramAccount?.pollingEnabled
                            ? '后台轮询（免公网域名）'
                            : '手动同步'}
                    </strong>
                  </div>
                </div>
                <div className="settings-hub-card-foot">
                  <span className={telegramAccount?.lastError ? 'settings-hub-card-error' : undefined}>
                    {csAccess.isLocked
                      ? '当前团队未开通智能客服权限，点击可预览说明'
                      : telegramAccount?.lastError
                        ? telegramAccount.lastError
                        : telegramAccount?.botLink
                          ? `获客链接：${telegramAccount.botLink}`
                          : '@BotFather 30 秒免费创建，个人独立隔离'}
                  </span>
                  <span className="settings-hub-card-cta">{csAccess.isLocked ? '查看说明' : '进入配置'} <ArrowRight size={13} /></span>
                </div>
              </button>

              <button
                type="button"
                id="feishu-settings"
                className="settings-hub-card"
                onClick={() => setSection('feishu')}
              >
                <div className="settings-hub-card-top">
                  <div className="settings-hub-card-title">
                    <span className="settings-hub-icon tone-feishu"><ChatsCircle size={20} weight="duotone" /></span>
                    <div>
                      <h3 style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                        飞书机器人（Feishu / Lark）
                        <span className="settings-scope-badge is-personal">个人配置</span>
                      </h3>
                      <p>绑定你自己的飞书应用，接入外部客户群与私聊并 AI 起草回复</p>
                    </div>
                  </div>
                  <span className={`status-badge ${feishuBadgeClass}`}>
                    {!csAccess.isLocked && feishuAccount?.enabled && !isGuest && !feishuAccount.lastError ? <CheckCircle size={11} /> : !csAccess.isLocked && feishuAccount?.lastError ? <WarningCircle size={11} /> : null}
                    {feishuStatusLabel}
                  </span>
                </div>
                <div className="settings-hub-meta">
                  <div>
                    <span>个人机器人</span>
                    <strong>{csAccess.isLocked ? '仅企业 SVIP 可用' : (feishuAccount?.botName || (feishuAccount?.appId ? feishuAccount.appId : '未绑定'))}</strong>
                  </div>
                  <div>
                    <span>开放平台节点</span>
                    <strong>{feishuAccount?.apiBaseUrl?.includes('larksuite') ? 'Lark 国际版' : '飞书中国版'}</strong>
                  </div>
                </div>
                <div className="settings-hub-card-foot">
                  <span className={feishuAccount?.lastError ? 'settings-hub-card-error' : undefined}>
                    {csAccess.isLocked
                      ? '当前团队未开通智能客服权限，点击可预览说明'
                      : feishuAccount?.lastError
                        ? feishuAccount.lastError
                        : feishuAccount?.lastEventAt
                          ? `最近收信：${formatShortTime(feishuAccount.lastEventAt)}`
                          : '个人独立回调地址，支持外部群引用回复'}
                  </span>
                  <span className="settings-hub-card-cta">{csAccess.isLocked ? '查看说明' : '进入配置'} <ArrowRight size={13} /></span>
                </div>
              </button>

              <button
                type="button"
                id="desktop-settings"
                className="settings-hub-card"
                onClick={() => setSection('desktop')}
              >
                <div className="settings-hub-card-top">
                  <div className="settings-hub-card-title">
                    <span className="settings-hub-icon tone-ai"><Desktop size={20} weight="duotone" /></span>
                    <div>
                      <h3 style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                        本机电脑操作（桌面端）
                        <span className="settings-scope-badge is-personal">本机策略</span>
                      </h3>
                      <p>配置桌面应用白名单、Word 授权目录与人工确认/急停规则</p>
                    </div>
                  </div>
                  <span className={`status-badge ${!isGuest && isDesktopClient() && desktopPolicyQuery.data?.enabled ? 'status-success' : 'status-muted'}`}>
                    {!isGuest && isDesktopClient() && desktopPolicyQuery.data?.enabled ? <CheckCircle size={11} /> : null}
                    {!isDesktopClient() ? '仅桌面端' : isGuest ? '游客只读' : desktopPolicyQuery.data?.enabled ? '已开启' : '未开启'}
                  </span>
                </div>
                <div className="settings-hub-meta">
                  <div>
                    <span>应用白名单</span>
                    <strong>{!isDesktopClient() ? '需使用桌面端' : isGuest ? '登录后查看' : `${desktopPolicyQuery.data?.allowedApps.length ?? 0} 个应用`}</strong>
                  </div>
                  <div>
                    <span>Word 授权目录</span>
                    <strong>{!isDesktopClient() ? '需使用桌面端' : isGuest ? '登录后查看' : `${desktopPolicyQuery.data?.allowedDirectories.length ?? 0} 个目录`}</strong>
                  </div>
                </div>
                <div className="settings-hub-card-foot">
                  <span>支持浏览器、Excel 填表与 Word 模板填充后本机自动打开</span>
                  <span className="settings-hub-card-cta">{isDesktopClient() ? '进入配置' : '查看说明'} <ArrowRight size={13} /></span>
                </div>
              </button>
            </div>
          </section>

          <section className="settings-hub-block" aria-label="团队共享配置">
            <div className="settings-hub-block-head">
              <h2>团队共享配置</h2>
              <p>全团队共用的统一对外发信通道，避免每位成员重复配置企业发件邮箱</p>
            </div>

            <div className="settings-hub-grid">
              <button
                type="button"
                id="email-settings"
                className="settings-hub-card"
                onClick={() => setSection('email')}
              >
                <div className="settings-hub-card-top">
                  <div className="settings-hub-card-title">
                    <span className="settings-hub-icon tone-smtp"><PaperPlaneTilt size={20} weight="duotone" /></span>
                    <div>
                      <h3 style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                        发件邮箱（SMTP）
                        <span className="settings-scope-badge is-team">团队共享</span>
                      </h3>
                      <p>审批通过后自动发送客户跟进邮件与报价单附件（团队共用）</p>
                    </div>
                  </div>
                  <span className={`status-badge ${emailStatus?.ready ? 'status-success' : emailQuery.isError ? 'status-error' : 'status-muted'}`}>
                    {emailStatus?.ready ? <CheckCircle size={11} /> : null}{emailStatusLabel}
                  </span>
                </div>
                <div className="settings-hub-meta">
                  <div>
                    <span>SMTP 服务器</span>
                    <strong>{emailStatus?.host ? `${emailStatus.host}:${emailStatus.port ?? 587}` : '未配置'}</strong>
                  </div>
                  <div>
                    <span>发件人地址</span>
                    <strong>{emailStatus?.fromAddress || '未配置'}</strong>
                  </div>
                </div>
                <div className="settings-hub-card-foot">
                  <span>{emailStatus?.passwordConfigured ? '团队授权码已加密存储' : '支持 SSL / STARTTLS 加密传输'}</span>
                  <span className="settings-hub-card-cta">进入配置 <ArrowRight size={13} /></span>
                </div>
              </button>
            </div>
          </section>

          {inRouter ? (
            <section className="settings-hub-block" aria-label="工作区与治理快捷入口">
              <div className="settings-hub-block-head">
                <h2>组织与治理</h2>
                <p>成员角色、AI Token 额度、多团队工作区与审批审计入口</p>
              </div>
              <div className="settings-quick-grid">
                {isAdmin ? (
                  <>
                    <Link className="settings-quick-card" to="/app/admin/members">
                      <span className="settings-quick-icon"><UsersThree size={18} /></span>
                      <span>
                        <strong>成员管理与额度</strong>
                        <small>角色权限、账号状态与团队成员配置</small>
                      </span>
                      <ArrowRight size={14} className="settings-quick-arrow" />
                    </Link>
                    <Link className="settings-quick-card" to="/app/admin/team">
                      <span className="settings-quick-icon"><Buildings size={18} /></span>
                      <span>
                        <strong>团队与工作区</strong>
                        <small>团队资料、套餐预算与工作区切换</small>
                      </span>
                      <ArrowRight size={14} className="settings-quick-arrow" />
                    </Link>
                  </>
                ) : null}
                <Link className="settings-quick-card" to="/app/approvals">
                  <span className="settings-quick-icon"><ShieldCheck size={18} /></span>
                  <span>
                    <strong>审批中心</strong>
                    <small>高风险发信与跟进动作人工确认</small>
                  </span>
                  <ArrowRight size={14} className="settings-quick-arrow" />
                </Link>
                <Link className="settings-quick-card" to="/app/audit-logs">
                  <span className="settings-quick-icon"><ClockCounterClockwise size={18} /></span>
                  <span>
                    <strong>操作审计日志</strong>
                    <small>追踪成员配置修改、导入与审批记录</small>
                  </span>
                  <ArrowRight size={14} className="settings-quick-arrow" />
                </Link>
              </div>
            </section>
          ) : null}
        </div>
      ) : (
        <div className="settings-content">
          <div className="settings-subpage-bar">
            <button
              type="button"
              className="settings-back-button"
              onClick={() => setSection('hub')}
            >
              <ArrowLeft size={14} />返回全部设置
            </button>
            <div className="settings-subpage-tabs" role="tablist" aria-label="设置模块切换">
              {SUBPAGE_TABS.map((tab) => (
                <button
                  key={tab.key}
                  type="button"
                  role="tab"
                  aria-selected={section === tab.key}
                  className={`settings-subpage-tab${section === tab.key ? ' is-active' : ''}`}
                  onClick={() => setSection(tab.key)}
                >
                  {tab.label}
                </button>
              ))}
            </div>
          </div>

          {section === 'model' ? (
            <>
              <section className="surface settings-section" id="model">
                <div className="panel-header">
                  <div>
                    <h2>默认 AI 模型</h2>
                    <p>用于 MCP 轻辅助模式、企业知识库问答、向量检索与聊天分析，与自主 Agent 通道独立保存</p>
                  </div>
                  <span className={`status-badge ${modelStatus?.ready ? 'status-success' : modelQuery.isError ? 'status-error' : 'status-muted'}`}>
                    {modelStatus?.ready ? <CheckCircle size={11} /> : null}{defaultModelStatusLabel}
                  </span>
                </div>
                {modelQuery.isPending
                  ? <div className="settings-form" role="status">正在读取默认模型配置…</div>
                  : <DefaultAiModelForm status={modelStatus} isGuest={isGuest} />}
              </section>

              <section className="surface settings-section" id="agent-model">
                <div className="panel-header">
                  <div>
                    <h2>自主 Agent 专用模型</h2>
                    <p>用于自主 Agent 空间的多步规划与总结（如火山引擎方舟 Agent Plan），单独加密保存</p>
                  </div>
                  <span className={`status-badge ${modelStatus?.agent?.ready ? 'status-success' : modelQuery.isError ? 'status-error' : 'status-muted'}`}>
                    {modelStatus?.agent?.ready ? <CheckCircle size={11} /> : null}{agentModelStatusLabel}
                  </span>
                </div>
                {modelQuery.isPending
                  ? <div className="settings-form" role="status">正在读取 Agent 模型配置…</div>
                  : <AgentAiModelForm status={modelStatus} isGuest={isGuest} />}
              </section>

              {!modelQuery.isPending ? <ModelUsageSummaryCard status={modelStatus} /> : null}
            </>
          ) : null}

          {section === 'email' ? (
            <section className="surface settings-section" id="email-settings">
              <div className="panel-header">
                <div><h2>发件邮箱</h2><p>配置审批通过后发送客户邮件的 SMTP 通道</p></div>
                <span className={`status-badge ${emailStatus?.ready ? 'status-success' : emailQuery.isError ? 'status-error' : 'status-muted'}`}>
                  {emailStatus?.ready ? <CheckCircle size={11} /> : null}{emailStatusLabel}
                </span>
              </div>
              {emailQuery.isPending
                ? <div className="settings-form" role="status">正在读取邮箱配置…</div>
                : <EmailSettingsForm status={emailStatus} isGuest={isGuest} />}
            </section>
          ) : null}

          {section === 'mailbox' ? <MailAccountSettings /> : null}

          {section === 'telegram' ? (
            csAccess.isLocked ? (
              <CustomerServiceLockedView
                compact
                title="Telegram Bot 外贸客服未解锁"
                reason={csAccess.unavailableReason}
                highlights={[
                  '支持 @BotFather Bot Token 加密保存、一键绑定 Webhook 与后台自动轮询',
                  '自动生成海外买家 t.me 获客链接与 /start 欢迎语',
                  '支持私聊与外部客户群收发、AI 多语种起草与 CRM 线索打通',
                ]}
                backLabel="返回全部设置"
                onBack={() => setSection('hub')}
              />
            ) : <TelegramAccountSettings />
          ) : null}

          {section === 'feishu' ? (
            csAccess.isLocked ? (
              <CustomerServiceLockedView
                compact
                title="飞书机器人配置未解锁"
                reason={csAccess.unavailableReason}
                highlights={[
                  '支持飞书中国版与 Lark 国际版自建应用接入，App Secret 密文存储',
                  '自动完成飞书事件回调验证、支持 AES-256-CBC 加密与签名校验',
                  '外部客户群自动识别群名与发言人昵称，支持精准引用回复与建线索',
                ]}
                backLabel="返回全部设置"
                onBack={() => setSection('hub')}
              />
            ) : <FeishuAccountSettings />
          ) : null}

          {section === 'desktop' ? <DesktopControlSettings /> : null}
        </div>
      )}
    </section>
  )
}

function formatShortTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value))
}
