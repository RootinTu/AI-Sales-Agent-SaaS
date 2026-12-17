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

  it('发布清单接口不可用时自动降级为内置兜底版本且下载链接保持可用', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 503 }))

    renderLanding(['/welcome'])

    expect(await screen.findByText('内置版本兜底')).toBeInTheDocument()
    const downloadLink = screen.getByRole('link', { name: /立即下载/ })
    expect(downloadLink.getAttribute('href')).toContain('_x64-setup.exe')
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
