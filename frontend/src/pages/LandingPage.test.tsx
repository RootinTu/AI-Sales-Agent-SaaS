import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { LandingPage } from './LandingPage'
import { RootEntry } from './RootEntry'
import { fetchRequestMethod, fetchRequestUrl } from '../test/fetch-request'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  delete (window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__
  sessionStorage.clear()
  localStorage.clear()
})

function renderLanding(initialEntries: string[] = ['/welcome']) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, retryDelay: 0 },
    },
  })
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={initialEntries}>
        <Routes>
          <Route path="/" element={<RootEntry />} />
          <Route path="/welcome" element={<LandingPage />} />
          <Route path="/login" element={<h1>登录工作台页面</h1>} />
          <Route path="/app/today" element={<h1>今日工作台页面</h1>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('LandingPage & RootEntry', () => {
  it('同步最新桌面版本并支持切换国内加速通道与 GitHub 直连', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      if (fetchRequestUrl(input).endsWith('/api/public/desktop/latest') && fetchRequestMethod(input, init) === 'GET') {
        return new Response(
          JSON.stringify({
            version: '2.1.1',
            tag: 'desktop-v2.1.1',
            publishedAt: '2026-12-18T08:00:00Z',
            notes: 'AI Sales Agent 2.1.1。\n\n- 新增官网直达下载通道。\n- 优化 Word 模板并发锁。',
            installerName: 'AI.Sales.Agent_2.1.1_x64-setup.exe',
            githubDownloadUrl:
              'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.1/AI.Sales.Agent_2.1.1_x64-setup.exe',
            releasePageUrl: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/tag/desktop-v2.1.1',
            manifestUrl: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/latest/download/latest.json',
            channels: [
              {
                id: 'gh-proxy',
                label: '国内加速节点 1',
                url: 'https://gh-proxy.com/https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.1/AI.Sales.Agent_2.1.1_x64-setup.exe',
                recommended: true,
                mirrored: true,
              },
              {
                id: 'github-direct',
                label: 'GitHub 官方直连',
                url: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.1/AI.Sales.Agent_2.1.1_x64-setup.exe',
                recommended: false,
                mirrored: false,
              },
            ],
            source: 'live',
            checkedAt: '2026-12-18T08:05:00Z',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        )
      }
      return new Response(null, { status: 404 })
    })

    const user = userEvent.setup()
    renderLanding(['/welcome'])

    expect(await screen.findByText('已同步 GitHub 最新版本')).toBeInTheDocument()
    expect(screen.getByText('新增官网直达下载通道。')).toBeInTheDocument()

    const primaryDownload = screen.getByRole('link', { name: /下载 Windows 桌面端 \(v2\.1\.1\)/ })
    expect(primaryDownload).toHaveAttribute(
      'href',
      'https://gh-proxy.com/https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.1/AI.Sales.Agent_2.1.1_x64-setup.exe',
    )

    await user.click(screen.getByRole('radio', { name: /GitHub 官方直连/ }))

    await waitFor(() => {
      expect(screen.getByRole('link', { name: /立即下载 \(GitHub 官方直连\)/ })).toHaveAttribute(
        'href',
        'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.1/AI.Sales.Agent_2.1.1_x64-setup.exe',
      )
    })
  })

  it('stale-cache 过期缓存不再标记为最新正式版或已同步成功', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(
      JSON.stringify({
        version: '2.1.1',
        tag: 'desktop-v2.1.1',
        publishedAt: '2026-12-18T08:00:00Z',
        notes: 'AI Sales Agent 2.1.1。',
        installerName: 'AI.Sales.Agent_2.1.1_x64-setup.exe',
        githubDownloadUrl: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.1/AI.Sales.Agent_2.1.1_x64-setup.exe',
        releasePageUrl: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/tag/desktop-v2.1.1',
        manifestUrl: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/latest/download/latest.json',
        channels: [
          {
            id: 'github-direct',
            label: 'GitHub 官方直连',
            url: 'https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.1/AI.Sales.Agent_2.1.1_x64-setup.exe',
            recommended: true,
            mirrored: false,
          },
        ],
        source: 'stale-cache',
        checkedAt: '2026-12-18T09:00:00Z',
      }),
      { status: 200, headers: { 'Content-Type': 'application/json' } },
    ))

    renderLanding(['/welcome'])

    expect(await screen.findByText('上游刷新失败，当前展示历史缓存版本')).toBeInTheDocument()
    expect(screen.getByText(/缓存版本 v2\.1\.1 · 最新发布信息刷新失败，暂沿用历史缓存/)).toBeInTheDocument()
    expect(screen.queryByText('已同步 GitHub 最新版本')).not.toBeInTheDocument()
    expect(screen.queryByText(/最新正式版/)).not.toBeInTheDocument()
  })

  it('发布清单接口不可用时回退至已验证历史正式版 2.1.2，绝不暴露未发布的 2.1.3 或虚假下载链接', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 503 }))

    const { container } = renderLanding(['/welcome'])

    expect(await screen.findByText('发布接口暂不可用，已回退至已验证历史正式版')).toBeInTheDocument()
    expect(screen.getByText(/已验证历史正式版 v2\.1\.2 · 最新发布信息暂不可用/)).toBeInTheDocument()
    expect(screen.queryByText(/v2\.1\.3/)).not.toBeInTheDocument()
    expect(container.textContent).not.toContain('2.1.3')

    const links = Array.from(container.querySelectorAll('a'))
    expect(links.every((a) => !(a.getAttribute('href') ?? '').includes('2.1.3'))).toBe(true)

    const downloadLink = screen.getByRole('link', { name: /立即下载/ })
    expect(downloadLink.getAttribute('href')).toContain('desktop-v2.1.2/AI.Sales.Agent_2.1.2_x64-setup.exe')
  })

  it('支持跳转登录工作台以及免登录游客体验', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 503 }))
    const user = userEvent.setup()

    const first = renderLanding(['/welcome'])
    await user.click(screen.getByRole('button', { name: /进入网页工作台/ }))
    expect(await screen.findByRole('heading', { name: '登录工作台页面' })).toBeInTheDocument()
    first.unmount()

    renderLanding(['/welcome'])
    await user.click(screen.getAllByRole('button', { name: '免登录游客体验' })[0])
    expect(await screen.findByRole('heading', { name: '今日工作台页面' })).toBeInTheDocument()
    expect(sessionStorage.getItem('sales-agent:guest-mode')).toBe('true')
  })

  it('根路径在浏览器中展示引导页，在桌面客户端中直达工作台', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 503 }))

    const webRender = renderLanding(['/'])
    expect(await screen.findByRole('heading', { name: /把每一轮客户沟通/ })).toBeInTheDocument()
    webRender.unmount()
    cleanup()

    ;(window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__ = {}
    renderLanding(['/'])
    expect(await screen.findByRole('heading', { name: '今日工作台页面' })).toBeInTheDocument()
  })
})
