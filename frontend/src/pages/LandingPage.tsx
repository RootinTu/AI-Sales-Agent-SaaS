import {
  ArrowRight,
  ArrowSquareOut,
  BookOpenText,
  Brain,
  Briefcase,
  ChatsCircle,
  CheckCircle,
  CloudArrowDown,
  Desktop,
  FileDoc,
  Globe,
  HardDrives,
  Lightning,
  LockKey,
  ShieldCheck,
  Sparkle,
  TerminalWindow,
  WindowsLogo,
  XCircle,
} from '@phosphor-icons/react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useMemo, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import {
  FALLBACK_DESKTOP_RELEASE,
  getLatestDesktopRelease,
  type DesktopReleaseChannel,
  type DesktopReleaseInfo,
} from '../api/desktop-release-api'
import { enterGuestMode } from '../auth/guest-session'
import './landing.css'

type ShowcaseTab = 'desktop' | 'workspace'

interface CapabilityItem {
  title: string
  description: string
  tag: string
  icon: typeof Briefcase
}

interface ComparisonRow {
  feature: string
  web: string
  webSupported: boolean | 'partial'
  desktop: string
  desktopSupported: boolean
}

const CAPABILITIES: CapabilityItem[] = [
  {
    title: '全链路销售 CRM 工作台',
    description: '线索、客户、商机、报价单、合同与回款提醒集中协同，自动沉淀每次沟通上下文。',
    tag: 'CRM · 商机跟进',
    icon: Briefcase,
  },
  {
    title: '33+ AI 读写工具与人工审批',
    description: '模型可读取线索/报价并批量起草动作，高风险变更触发人工确认弹窗与分级审核。',
    tag: 'Agent · 安全可控',
    icon: Brain,
  },
  {
    title: '多渠道统一智能客服',
    description: '邮件、Telegram、飞书与企微会话统一汇聚，自动检索知识库并生成可审核回复草稿。',
    tag: 'Omnichannel · 即时响应',
    icon: ChatsCircle,
  },
  {
    title: '企业知识库与审计追溯',
    description: '支持文档向量检索、引用溯源、租户级数据隔离与全链路操作审计日志留痕。',
    tag: 'Knowledge · 合规留痕',
    icon: BookOpenText,
  },
]

const DESKTOP_PILLARS = [
  {
    icon: FileDoc,
    badge: '双轨本地引擎',
    title: 'Word 原生读写 + 浏览器/Excel UI 协同',
    description:
      '桌面端内置 Rust 原生 .docx 模板填充引擎，自动另存新文件并在本机 Word 打开预览；浏览器与 Excel 则由 Sidecar 引擎完成精准表单与表格协同。',
  },
  {
    icon: Lightning,
    badge: '断点接力协议',
    title: '无状态 Pause & Resume，最长 20 步稳态执行',
    description:
      '云端规划动作、桌面端回传执行回执与裁剪后的 UI 树，不阻塞 SSE 并发对话线程；即便网络波动或等待人工确认，也能从断点无缝接力。',
  },
  {
    icon: ShieldCheck,
    badge: '三层安全风控',
    title: '默认关闭开关 · 授权目录沙箱 · 悬浮急停条',
    description:
      '仅可操作你加入白名单的应用与授权文件夹，不可绕过黑名单拦截高危热键与系统进程；执行期间右上角常驻置顶悬浮急停条随时一键终止。',
  },
]

const COMPARISON_ROWS: ComparisonRow[] = [
  {
    feature: '线索 / 客户 / 商机 / 报价合同全链路管理',
    web: '完整支持',
    webSupported: true,
    desktop: '完整支持',
    desktopSupported: true,
  },
  {
    feature: 'AI 助手与 33+ CRM 工具批量协同',
    web: '完整支持',
    webSupported: true,
    desktop: '完整支持',
    desktopSupported: true,
  },
  {
    feature: '邮件 / 飞书 / Telegram 多渠道统一工作台',
    web: '完整支持',
    webSupported: true,
    desktop: '完整支持',
    desktopSupported: true,
  },
  {
    feature: '免安装浏览器即开即用（Mac / Linux / 移动端）',
    web: '原生直达',
    webSupported: true,
    desktop: '需 Windows 10/11',
    desktopSupported: true,
  },
  {
    feature: '本机浏览器 / Excel 自动化填表与 UI 读取',
    web: '受浏览器沙箱限制',
    webSupported: false,
    desktop: 'Sidecar 双轨引擎支持',
    desktopSupported: true,
  },
  {
    feature: '原生 Word (.docx) 模板填充并自动打开预览',
    web: '不支持本机预览',
    webSupported: false,
    desktop: 'Rust 原生引擎 + 强制另存新文件',
    desktopSupported: true,
  },
  {
    feature: '应用白名单、授权目录沙箱与置顶急停守护条',
    web: '不适用',
    webSupported: 'partial',
    desktop: '内置三层安全风控',
    desktopSupported: true,
  },
  {
    feature: 'Minisign 签名验证 + 断点续传自动更新',
    web: '刷新网页即更新',
    webSupported: true,
    desktop: '四镜像加速 + 自动静默校验升级',
    desktopSupported: true,
  },
]

function formatReleaseDate(value: string | null): string {
  if (!value) return '2026-12-17'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleDateString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  })
}

function parseReleaseNotes(notes: string): string[] {
  const lines = notes
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line.startsWith('- '))
    .map((line) => line.slice(2).trim())
    .filter(Boolean)
  if (lines.length > 0) return lines
  return notes
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .slice(0, 4)
}

function resolveDefaultChannel(channels: DesktopReleaseChannel[]): DesktopReleaseChannel {
  return channels.find((item) => item.recommended) ?? channels[0] ?? FALLBACK_DESKTOP_RELEASE.channels[0]
}

export function LandingPage() {
  const navigate = useNavigate()
  const location = useLocation()
  const queryClient = useQueryClient()
  const [showcaseTab, setShowcaseTab] = useState<ShowcaseTab>('desktop')
  const [selectedChannelId, setSelectedChannelId] = useState<string | null>(null)

  const releaseQuery = useQuery<DesktopReleaseInfo>({
    queryKey: ['desktop-release-latest'],
    queryFn: getLatestDesktopRelease,
    staleTime: 5 * 60 * 1000,
    retry: 1,
  })

  const release = releaseQuery.data ?? FALLBACK_DESKTOP_RELEASE
  const channels = release.channels.length > 0 ? release.channels : FALLBACK_DESKTOP_RELEASE.channels

  const selectedChannel = useMemo(() => {
    if (selectedChannelId) {
      const matched = channels.find((item) => item.id === selectedChannelId)
      if (matched) return matched
    }
    return resolveDefaultChannel(channels)
  }, [channels, selectedChannelId])

  const noteItems = useMemo(() => parseReleaseNotes(release.notes), [release.notes])
  const isFreshSynced = releaseQuery.isSuccess && (release.source === 'live' || release.source === 'cache')
  const isStaleCache = releaseQuery.isSuccess && release.source === 'stale-cache'

  useEffect(() => {
    if (location.hash === '#download') {
      const el = document.getElementById('download')
      if (el && typeof el.scrollIntoView === 'function') {
        el.scrollIntoView({ behavior: 'smooth', block: 'start' })
      }
    }
  }, [location.hash])

  function handleEnterGuestMode() {
    enterGuestMode()
    queryClient.clear()
    navigate('/app/today')
  }

  function scrollToSection(sectionId: string) {
    const el = document.getElementById(sectionId)
    if (el && typeof el.scrollIntoView === 'function') {
      el.scrollIntoView({ behavior: 'smooth', block: 'start' })
    }
  }

  return (
    <div className="landing-page">
      <header className="landing-header">
        <div className="landing-container landing-header-inner">
          <Link to="/welcome" className="landing-brand" aria-label="AI Sales Agent 首页">
            <span className="brand-symbol" aria-hidden>
              <img src="/brand-mark.png" alt="" />
            </span>
            <span className="landing-brand-copy">
              <strong>AI Sales Agent</strong>
              <small>端云协同销售工作台</small>
            </span>
          </Link>

          <nav className="landing-nav" aria-label="页面导航">
            <a href="#capabilities" onClick={(e) => { e.preventDefault(); scrollToSection('capabilities') }}>核心能力</a>
            <a href="#desktop" onClick={(e) => { e.preventDefault(); scrollToSection('desktop') }}>2.1.0 桌面协同</a>
            <a href="#compare" onClick={(e) => { e.preventDefault(); scrollToSection('compare') }}>版本对比</a>
            <a href="#download" onClick={(e) => { e.preventDefault(); scrollToSection('download') }}>下载安装</a>
          </nav>

          <div className="landing-header-actions">
            <Link to="/login" className="landing-btn landing-btn-ghost">
              登录工作台
            </Link>
            <a
              href="#download"
              className="landing-btn landing-btn-primary"
              onClick={(e) => { e.preventDefault(); scrollToSection('download') }}
            >
              <WindowsLogo size={16} weight="fill" />
              <span>下载桌面端</span>
            </a>
          </div>
        </div>
      </header>

      <main>
        <section className="landing-hero">
          <div className="landing-container landing-hero-grid">
            <div className="landing-hero-copy">
              <div className="landing-version-pill">
                <Sparkle size={14} weight="fill" />
                <span>
                  {isFreshSynced
                    ? `v${release.version} 最新正式版 · 端云桌面协同已上线`
                    : isStaleCache
                      ? `缓存版本 v${release.version} · 最新发布信息刷新失败，暂沿用历史缓存`
                      : `已验证历史正式版 v${release.version} · 最新发布信息暂不可用`}
                </span>
              </div>

              <h1>把每一轮客户沟通，转化为可执行的销售推进与本机协作</h1>
              <p className="landing-hero-lead">
                将全链路销售 CRM、33+ AI 读写工具、多渠道统一客服，与 Windows 本机浏览器 / Excel 操控及原生 Word（.docx）模板引擎合二为一，让 AI 既能在线推进商机，也能安全协助处理本机办公文档。
              </p>

              <div className="landing-hero-actions">
                <a
                  href={selectedChannel.url}
                  className="landing-btn landing-btn-primary landing-btn-lg"
                  download={release.installerName}
                >
                  <CloudArrowDown size={19} weight="bold" />
                  <span>下载 Windows 桌面端 (v{release.version})</span>
                </a>
                <button
                  type="button"
                  className="landing-btn landing-btn-secondary landing-btn-lg"
                  onClick={() => navigate('/login')}
                >
                  <span>进入网页工作台</span>
                  <ArrowRight size={17} />
                </button>
                <button
                  type="button"
                  className="landing-btn landing-btn-outline landing-btn-lg"
                  onClick={handleEnterGuestMode}
                >
                  <span>免登录游客体验</span>
                </button>
              </div>

              <ul className="landing-trust-strip" aria-label="客户端特性">
                <li>
                  <CheckCircle size={15} weight="fill" />
                  <span>Windows 10/11 (x64) · NSIS 一键安装</span>
                </li>
                <li>
                  <CheckCircle size={15} weight="fill" />
                  <span>Minisign 私钥签名与断点续传升级</span>
                </li>
                <li>
                  <CheckCircle size={15} weight="fill" />
                  <span>企业私有化部署与租户隔离</span>
                </li>
              </ul>
            </div>

            <div className="landing-showcase" aria-label="产品能力预览">
              <div className="landing-showcase-chrome">
                <div className="landing-window-dots" aria-hidden>
                  <span />
                  <span />
                  <span />
                </div>
                <div className="landing-showcase-tabs" role="tablist" aria-label="场景预览切换">
                  <button
                    type="button"
                    role="tab"
                    aria-selected={showcaseTab === 'desktop'}
                    className={showcaseTab === 'desktop' ? 'is-active' : ''}
                    onClick={() => setShowcaseTab('desktop')}
                  >
                    <Desktop size={14} />
                    <span>端云桌面协同</span>
                  </button>
                  <button
                    type="button"
                    role="tab"
                    aria-selected={showcaseTab === 'workspace'}
                    className={showcaseTab === 'workspace' ? 'is-active' : ''}
                    onClick={() => setShowcaseTab('workspace')}
                  >
                    <Globe size={14} />
                    <span>AI 销售工作台</span>
                  </button>
                </div>
              </div>

              {showcaseTab === 'desktop' ? (
                <div className="landing-showcase-body">
                  <div className="landing-sim-prompt">
                    <span className="landing-sim-role">销售指令</span>
                    <p>根据「星河智能」最新商机报价，填充公司 Word 报价单模板并另存到授权目录，生成后在 Word 中打开供我核对。</p>
                  </div>

                  <div className="landing-sim-steps">
                    <div className="landing-sim-step is-done">
                      <CheckCircle size={16} weight="fill" />
                      <div>
                        <strong>1. 云端读取 CRM 商机与产品目录</strong>
                        <span>已拉取报价明细（3 项硬件 + 年度维保服务，合计 ¥284,000）</span>
                      </div>
                    </div>
                    <div className="landing-sim-step is-done">
                      <CheckCircle size={16} weight="fill" />
                      <div>
                        <strong>2. Rust 原生 .docx 模板安全填充</strong>
                        <span>已校验授权目录沙箱，另存为 `星河智能_正式报价单_v2.docx`（不覆盖原件）</span>
                      </div>
                    </div>
                    <div className="landing-sim-step is-active">
                      <TerminalWindow size={16} weight="fill" />
                      <div>
                        <strong>3. 自动唤醒本机 Microsoft Word 预览</strong>
                        <span>置顶悬浮急停条 `desktop-guard` 全程守护 · 可随时暂停或中止</span>
                      </div>
                    </div>
                  </div>

                  <div className="landing-sim-guard">
                    <span className="landing-guard-dot" aria-hidden />
                    <span>本机风控已开启 · 白名单：WINWORD.EXE, EXCEL.EXE, msedge.exe</span>
                    <em>审计已记录</em>
                  </div>
                </div>
              ) : (
                <div className="landing-showcase-body">
                  <div className="landing-sim-metrics">
                    <div className="landing-sim-kpi">
                      <span>今日待跟进商机</span>
                      <strong>12 笔</strong>
                      <small>3 笔高意向优先</small>
                    </div>
                    <div className="landing-sim-kpi">
                      <span>待人工确认动作</span>
                      <strong>2 项</strong>
                      <small>邮件发送 · 报价审批</small>
                    </div>
                    <div className="landing-sim-kpi">
                      <span>多渠道未读会话</span>
                      <strong>5 条</strong>
                      <small>飞书 / 邮件 / TG</small>
                    </div>
                  </div>

                  <div className="landing-sim-steps">
                    <div className="landing-sim-step is-done">
                      <CheckCircle size={16} weight="fill" />
                      <div>
                        <strong>AI 自动总结多轮客户跟进纪要</strong>
                        <span>提取预算区间、决策人关切点与预计签约周期</span>
                      </div>
                    </div>
                    <div className="landing-sim-step is-active">
                      <LockKey size={16} weight="fill" />
                      <div>
                        <strong>敏感动作进入人工审批队列</strong>
                        <span>对外发信、改价与批量写库须经确认后方可执行</span>
                      </div>
                    </div>
                  </div>

                  <div className="landing-sim-guard">
                    <HardDrives size={15} />
                    <span>云端与桌面客户端账号、会话与审计日志实时互通</span>
                    <em>网页即开即用</em>
                  </div>
                </div>
              )}
            </div>
          </div>
        </section>

        <section className="landing-section" id="capabilities">
          <div className="landing-container">
            <div className="landing-section-head">
              <span className="landing-eyebrow">CORE CAPABILITIES</span>
              <h2>一个工作台串联从获客到签约的完整销售闭环</h2>
              <p>无论是在浏览器里快速跟进客户，还是在桌面端协作处理办公文档，核心数据与权限体系保持完全一致。</p>
            </div>

            <div className="landing-cap-grid">
              {CAPABILITIES.map((item) => {
                const Icon = item.icon
                return (
                  <article key={item.title} className="landing-cap-card">
                    <div className="landing-cap-top">
                      <span className="landing-cap-icon" aria-hidden>
                        <Icon size={22} weight="duotone" />
                      </span>
                      <span className="landing-cap-tag">{item.tag}</span>
                    </div>
                    <h3>{item.title}</h3>
                    <p>{item.description}</p>
                  </article>
                )
              })}
            </div>
          </div>
        </section>

        <section className="landing-section landing-desktop-band" id="desktop">
          <div className="landing-container">
            <div className="landing-section-head is-light">
              <span className="landing-eyebrow">DESKTOP 2.1.0 RELEASE</span>
              <h2>为什么建议安装 Windows 桌面客户端？</h2>
              <p>2.1.0 带来端云协同与安全沙箱架构升级，在不越界的前提下让 AI 真正帮得上本机桌面业务。</p>
            </div>

            <div className="landing-pillar-grid">
              {DESKTOP_PILLARS.map((pillar) => {
                const Icon = pillar.icon
                return (
                  <article key={pillar.title} className="landing-pillar-card">
                    <div className="landing-pillar-badge">
                      <Icon size={17} weight="fill" />
                      <span>{pillar.badge}</span>
                    </div>
                    <h3>{pillar.title}</h3>
                    <p>{pillar.description}</p>
                  </article>
                )
              })}
            </div>
          </div>
        </section>

        <section className="landing-section" id="compare">
          <div className="landing-container">
            <div className="landing-section-head">
              <span className="landing-eyebrow">WEB VS DESKTOP</span>
              <h2>网页版与 Windows 桌面端能力对照</h2>
              <p>日常随时随地登录网页版管理 CRM 与客户沟通；需要处理本机 Word、Excel 或浏览器自动化任务时使用桌面端。</p>
            </div>

            <div className="landing-compare-wrap">
              <table className="landing-compare-table">
                <thead>
                  <tr>
                    <th scope="col">能力模块</th>
                    <th scope="col">网页浏览器版</th>
                    <th scope="col">Windows 桌面客户端</th>
                  </tr>
                </thead>
                <tbody>
                  {COMPARISON_ROWS.map((row) => (
                    <tr key={row.feature}>
                      <th scope="row">{row.feature}</th>
                      <td>
                        <span className={`landing-status ${row.webSupported === false ? 'is-no' : row.webSupported === 'partial' ? 'is-muted' : 'is-yes'}`}>
                          {row.webSupported === false ? (
                            <XCircle size={16} weight="fill" />
                          ) : (
                            <CheckCircle size={16} weight={row.webSupported === true ? 'fill' : 'regular'} />
                          )}
                          <span>{row.web}</span>
                        </span>
                      </td>
                      <td>
                        <span className="landing-status is-yes">
                          <CheckCircle size={16} weight="fill" />
                          <span>{row.desktop}</span>
                        </span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </section>

        <section className="landing-section landing-download-section" id="download">
          <div className="landing-container">
            <div className="landing-download-card">
              <div className="landing-download-main">
                <div className="landing-download-meta">
                  <span className="landing-version-tag">
                    <WindowsLogo size={15} weight="fill" />
                    <span>AI Sales Agent Desktop v{release.version}</span>
                  </span>
                  <span className={`landing-sync-badge ${isFreshSynced ? 'is-live' : isStaleCache ? 'is-stale' : 'is-fallback'}`}>
                    {releaseQuery.isFetching
                      ? '正在同步最新版本…'
                      : isFreshSynced
                        ? '已同步 GitHub 最新版本'
                        : isStaleCache
                          ? '上游刷新失败，当前展示历史缓存版本'
                          : '发布接口暂不可用，已回退至已验证历史正式版'}
                  </span>
                </div>

                <h2>下载 AI Sales Agent Windows 桌面客户端</h2>
                <p className="landing-download-sub">
                  安装包：<code>{release.installerName}</code> · 发布日期：{formatReleaseDate(release.publishedAt)} · 适用系统：Windows 10 / 11 (64 位)
                </p>

                <div className="landing-channel-block">
                  <div className="landing-channel-head">
                    <strong>选择下载线路</strong>
                    <span>国内网络优先选择加速节点，如某个节点拥堵可切换其他线路或 GitHub 直连</span>
                  </div>
                  <div className="landing-channel-list" role="radiogroup" aria-label="下载通道选择">
                    {channels.map((channel) => {
                      const active = channel.id === selectedChannel.id
                      return (
                        <button
                          key={channel.id}
                          type="button"
                          role="radio"
                          aria-checked={active}
                          className={`landing-channel-pill ${active ? 'is-active' : ''}`}
                          onClick={() => setSelectedChannelId(channel.id)}
                        >
                          <span>{channel.label}</span>
                          {channel.recommended ? <em>推荐</em> : null}
                        </button>
                      )
                    })}
                  </div>
                </div>

                <div className="landing-download-actions">
                  <a
                    href={selectedChannel.url}
                    className="landing-btn landing-btn-primary landing-btn-lg"
                    download={release.installerName}
                  >
                    <CloudArrowDown size={20} weight="bold" />
                    <span>立即下载 ({selectedChannel.label})</span>
                  </a>

                  <a
                    href={release.releasePageUrl}
                    target="_blank"
                    rel="noreferrer"
                    className="landing-btn landing-btn-outline landing-btn-lg"
                  >
                    <span>查看 GitHub Release 页面</span>
                    <ArrowSquareOut size={16} />
                  </a>
                </div>

                <p className="landing-download-hint">
                  当前下载链接：<code className="landing-url-preview">{selectedChannel.url}</code>
                </p>
              </div>

              <aside className="landing-download-notes" aria-label="版本更新摘要与安装说明">
                <h3>v{release.version} 更新摘要</h3>
                <ul>
                  {noteItems.map((item) => (
                    <li key={item}>
                      <CheckCircle size={15} weight="fill" />
                      <span>{item}</span>
                    </li>
                  ))}
                </ul>

                <div className="landing-install-guide">
                  <h4>首次安装与连接指引</h4>
                  <ol>
                    <li>运行下载的 <code>{release.installerName}</code> 完成安装。</li>
                    <li>在登录页「服务地址」确认或填写生产地址 <code>https://ai.likeasuka.icu</code>。</li>
                    <li>登录企业账号后，可在「设置 → 本机电脑操作」按需开启白名单应用与授权目录。</li>
                  </ol>
                </div>
              </aside>
            </div>
          </div>
        </section>
      </main>

      <footer className="landing-footer">
        <div className="landing-container landing-footer-inner">
          <div className="landing-footer-brand">
            <strong>AI Sales Agent</strong>
            <p>企业级 AI 销售跟进与端云桌面协同工作台。企业数据仅在授权工作区与本地沙箱内流转。</p>
          </div>
          <div className="landing-footer-links">
            <a href="#download" onClick={(e) => { e.preventDefault(); scrollToSection('download') }}>下载桌面端</a>
            <Link to="/login">登录网页工作台</Link>
            <button type="button" className="landing-footer-link-btn" onClick={handleEnterGuestMode}>
              免登录游客体验
            </button>
            <a href={release.releasePageUrl} target="_blank" rel="noreferrer">GitHub Releases</a>
          </div>
        </div>
      </footer>
    </div>
  )
}
