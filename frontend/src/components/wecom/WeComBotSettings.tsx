import { CheckCircle, WarningCircle } from '@phosphor-icons/react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, useState } from 'react'
import {
  getWeComBotConfig,
  reconnectWeComBot,
  saveWeComBotConfig,
  type WeComBotConfig,
  type WeComConnectionStatus,
} from '../../api/wecom-api'
import { useAuth } from '../../auth/use-auth'
import { SelectField } from '../forms/SelectField'

const CATEGORY_OPTIONS = [
  { value: 'OTHER', label: '其他资料（自动按文件名智能分类）' },
  { value: 'PRODUCT', label: '产品资料' },
  { value: 'PRICING', label: '价格与报价' },
  { value: 'PLAYBOOK', label: '销售方法' },
  { value: 'CASE_STUDY', label: '客户案例' },
  { value: 'POLICY', label: '制度与合规' },
]

const VISIBILITY_OPTIONS = [
  { value: 'TEAM', label: '团队共享（发文件前发「私有」可临时切私有）' },
  { value: 'PRIVATE', label: '个人私有（仅上传者本人可见）' },
]

const CONNECTION_LABELS: Record<WeComConnectionStatus, string> = {
  CONNECTED: '长连接已在线',
  CONNECTING: '正在连接…',
  DISCONNECTED: '未连接',
  ERROR: '连接异常',
  DISABLED: '未开启',
}

export function WeComBotSettings() {
  const session = useAuth()
  const isGuest = session.role === 'GUEST'
  const writable = ['OWNER', 'ADMIN'].includes(session.role)
  const query = useQuery({
    queryKey: ['wecom-bot-config'],
    queryFn: getWeComBotConfig,
    refetchInterval: (q) => (q.state.data?.connectionStatus === 'CONNECTING' ? 4000 : false),
  })
  const config = query.data
  const status = config?.connectionStatus ?? 'DISABLED'
  const badgeClass = status === 'CONNECTED'
    ? 'status-success'
    : status === 'ERROR'
      ? 'status-error'
      : status === 'CONNECTING'
        ? 'status-loading'
        : 'status-muted'

  return (
    <section className="surface settings-section" id="wecom-bot-settings">
      <div className="panel-header">
        <div>
          <h2>企业微信智能机器人</h2>
          <p>通过企微长连接按需接收文件：发送 .csv / .xlsx 自动导入线索池，发送 PDF / DOCX / TXT / MD 自动入库知识库</p>
        </div>
        <span className={`status-badge ${badgeClass}`}>
          {status === 'CONNECTED' ? <CheckCircle size={11} /> : status === 'ERROR' ? <WarningCircle size={11} /> : null}
          {isGuest ? '演示配置' : CONNECTION_LABELS[status]}
        </span>
      </div>
      {query.isPending ? (
        <p className="audit-state">正在读取企微机器人配置…</p>
      ) : query.isError ? (
        <p className="audit-state is-error" role="alert">{query.error.message}</p>
      ) : config ? (
        <WeComBotForm
          key={`${config.version}-${config.botId}-${config.enabled}`}
          config={config}
          writable={writable}
          isGuest={isGuest}
        />
      ) : null}
    </section>
  )
}

function WeComBotForm({ config, writable, isGuest }: { config: WeComBotConfig; writable: boolean; isGuest: boolean }) {
  const client = useQueryClient()
  const [botId, setBotId] = useState(config.botId)
  const [secret, setSecret] = useState('')
  const [wsUrl, setWsUrl] = useState(config.wsUrl || 'wss://openws.work.weixin.qq.com')
  const [enabled, setEnabled] = useState(config.enabled)
  const [autoImportLeads, setAutoImportLeads] = useState(config.autoImportLeads)
  const [autoImportKnowledge, setAutoImportKnowledge] = useState(config.autoImportKnowledge)
  const [defaultKnowledgeCategory, setDefaultKnowledgeCategory] = useState(config.defaultKnowledgeCategory)
  const [defaultKnowledgeVisibility, setDefaultKnowledgeVisibility] = useState(config.defaultKnowledgeVisibility)

  const saveMutation = useMutation({
    mutationFn: saveWeComBotConfig,
    onSuccess: (saved) => {
      setSecret('')
      client.setQueryData(['wecom-bot-config'], saved)
    },
  })

  const reconnectMutation = useMutation({
    mutationFn: reconnectWeComBot,
    onSuccess: (updated) => {
      client.setQueryData(['wecom-bot-config'], updated)
    },
  })

  const disabled = !writable || isGuest || saveMutation.isPending || reconnectMutation.isPending
  const botIdChanged = botId.trim() !== config.botId
  const missingSecret = (!config.secretConfigured || botIdChanged) && !secret.trim()

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    saveMutation.mutate({
      botId: botId.trim(),
      secret: secret.trim() || undefined,
      wsUrl: wsUrl.trim() || undefined,
      enabled,
      autoImportLeads,
      autoImportKnowledge,
      defaultKnowledgeCategory,
      defaultKnowledgeVisibility,
      version: config.version,
    })
  }

  const statusMessage = saveMutation.isError
    ? saveMutation.error.message
    : reconnectMutation.isError
      ? reconnectMutation.error.message
      : saveMutation.isSuccess
        ? enabled ? '配置已加密保存，正在建立企微长连接。' : '配置已保存，长连接已停用。'
        : reconnectMutation.isSuccess
          ? '已触发企微长连接重连，请稍候刷新查看状态。'
          : config.lastError
            ? config.lastError
            : !writable
              ? '由团队管理员配置机器人凭证；绑定企微 UserID 后可直接给机器人发文件导入。'
              : config.lastConnectedAt
                ? `最近连接成功：${formatDateTime(config.lastConnectedAt)}；无需公网域名或 IP 白名单。`
                : '在企微智能机器人 API 配置中选择「使用长连接」，复制 Bot ID 与 Secret 保存即可。'

  return (
    <form className="settings-form" onSubmit={handleSubmit}>
      <label>
        <span>Bot ID</span>
        <input
          aria-label="企微 Bot ID"
          type="text"
          required
          maxLength={128}
          value={botId}
          disabled={disabled}
          placeholder="例如：aib..."
          onChange={(event) => setBotId(event.target.value)}
        />
        <small>每个企微智能机器人只能绑定一个工作区，保持单条长连接。</small>
      </label>
      <label>
        <span>Secret</span>
        <input
          aria-label="企微 Bot Secret"
          type="password"
          maxLength={500}
          autoComplete="new-password"
          value={secret}
          disabled={disabled}
          placeholder={config.secretConfigured && !botIdChanged ? '已加密保存，留空表示不修改' : '请输入长连接 Secret'}
          onChange={(event) => setSecret(event.target.value)}
        />
        <small>仅以 AES-GCM 密文落库，页面不回显原文；更换 Bot ID 时需重新填写。</small>
      </label>
      <div className="settings-field">
        <span>知识库默认分类</span>
        <SelectField
          ariaLabel="企微知识库默认分类"
          value={defaultKnowledgeCategory}
          options={CATEGORY_OPTIONS}
          disabled={disabled}
          onChange={(value) => setDefaultKnowledgeCategory(value as WeComBotConfig['defaultKnowledgeCategory'])}
        />
      </div>
      <div className="settings-field">
        <span>知识库默认可见性</span>
        <SelectField
          ariaLabel="企微知识库默认可见性"
          value={defaultKnowledgeVisibility}
          options={VISIBILITY_OPTIONS}
          disabled={disabled}
          onChange={(value) => setDefaultKnowledgeVisibility(value as WeComBotConfig['defaultKnowledgeVisibility'])}
        />
      </div>
      <label className="field-span-2">
        <span>长连接网关地址</span>
        <input
          aria-label="企微长连接地址"
          type="url"
          required
          maxLength={500}
          value={wsUrl}
          disabled={disabled}
          placeholder="wss://openws.work.weixin.qq.com"
          onChange={(event) => setWsUrl(event.target.value)}
        />
        <small>标准企业微信保持默认即可，仅允许 wss:// 安全协议。</small>
      </label>
      <div className="settings-toggle-row field-span-2">
        <label>
          <input type="checkbox" checked={enabled} disabled={disabled} onChange={(event) => setEnabled(event.target.checked)} />
          <span>启用企微长连接</span>
        </label>
        <label>
          <input type="checkbox" checked={autoImportLeads} disabled={disabled} onChange={(event) => setAutoImportLeads(event.target.checked)} />
          <span>接收 .csv / .xlsx 自动导入线索池</span>
        </label>
        <label>
          <input type="checkbox" checked={autoImportKnowledge} disabled={disabled} onChange={(event) => setAutoImportKnowledge(event.target.checked)} />
          <span>接收 PDF / DOCX / TXT / MD 自动入库知识库</span>
        </label>
      </div>

      {config.recentImports.length > 0 ? (
        <div className="settings-subpanel field-span-2">
          <div className="settings-subpanel-header">
            <div>
              <h3>最近企微导入记录</h3>
              <p>记录通过企业微信智能机器人触发的线索与知识库导入结果。</p>
            </div>
          </div>
          <div className="settings-usage-table-wrap">
            <table className="settings-usage-table">
              <thead>
                <tr>
                  <th>时间</th>
                  <th>成员</th>
                  <th>类型</th>
                  <th>文件名</th>
                  <th>结果</th>
                  <th>摘要</th>
                </tr>
              </thead>
              <tbody>
                {config.recentImports.map((item) => (
                  <tr key={item.id}>
                    <td>{formatDateTime(item.createdAt)}</td>
                    <td>{item.memberName ?? item.wecomUserId}</td>
                    <td>{item.importType === 'LEAD' ? '线索导入' : '知识库文档'}</td>
                    <td>{item.filename}</td>
                    <td>{item.status === 'SUCCEEDED' ? '成功' : item.status === 'PROCESSING' ? '处理中' : '失败'}</td>
                    <td>{item.summary ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      ) : null}

      <div className="settings-form-actions">
        <span className={`model-test-result${saveMutation.isError || reconnectMutation.isError || Boolean(config.lastError) ? ' is-error' : ''}`} role="status">
          {statusMessage}
        </span>
        <button
          className="button button-secondary"
          type="button"
          disabled={disabled || !config.enabled || !config.secretConfigured}
          onClick={() => reconnectMutation.mutate()}
        >
          {reconnectMutation.isPending ? '重连中…' : '重新连接'}
        </button>
        <button
          className="button button-primary"
          type="submit"
          disabled={disabled || !botId.trim() || missingSecret}
        >
          {saveMutation.isPending ? '保存中…' : '保存机器人配置'}
        </button>
      </div>
    </form>
  )
}

function formatDateTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value))
}
