import { afterEach, describe, expect, it, vi } from 'vitest'
import { resumeDesktopAgentRun, streamMcpChatMessage, streamMcpChatStep } from './mcp-chat-api'
import { saveAuthTokens } from '../auth/auth-token-storage'

afterEach(() => {
  delete (window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__
  vi.restoreAllMocks()
  localStorage.clear()
  sessionStorage.clear()
})

const finalResponse = { conversationId: 'c1', messageId: 'm1', content: '你好世界', role: 'assistant', reasoningSummary: '', toolTraces: [], data: {}, createdAt: '2026-09-08T00:00:00Z' }
const frame = (type: string, data: unknown) => `event: ${type}\r\ndata: ${JSON.stringify(data)}\r\n\r\n`

describe('MCP SSE transport', () => {
  it('建立流前 401 刷新 JWT，新 token 用于流式重试', async () => {
    // 未过期 token：主动刷新不触发，401 由响应拦截器被动刷新并重试。
    const tokens = { accessToken: 'old-token', refreshToken: 'refresh-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-01-01T00:00:00Z' }
    saveAuthTokens(tokens, false)
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const request = input as Request
      if (request.url.endsWith('/auth/refresh')) return new Response(JSON.stringify({ ...tokens, accessToken: 'new-token' }), { headers: { 'Content-Type': 'application/json' } })
      if (request.headers.get('Authorization') === 'Bearer old-token') return new Response('{}', { status: 401, headers: { 'Content-Type': 'application/problem+json' } })
      expect(request.headers.get('Authorization')).toBe('Bearer new-token')
      return new Response(frame('done', finalResponse), { headers: { 'Content-Type': 'text/event-stream' } })
    })
    await expect(streamMcpChatMessage({ message: '查看待审批' }, vi.fn())).resolves.toEqual(finalResponse)
    expect(fetchMock).toHaveBeenCalledTimes(3)
  })

  it('Access Token 已过期时流式请求前主动刷新，一次成功', async () => {
    const tokens = { accessToken: 'old-token', refreshToken: 'refresh-token', accessTokenExpiresAt: '2026-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-01-01T00:00:00Z' }
    saveAuthTokens(tokens, false)
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const request = input as Request
      if (request.url.endsWith('/auth/refresh')) return new Response(JSON.stringify({ ...tokens, accessToken: 'new-token' }), { headers: { 'Content-Type': 'application/json' } })
      expect(request.headers.get('Authorization')).toBe('Bearer new-token')
      return new Response(frame('done', finalResponse), { headers: { 'Content-Type': 'text/event-stream' } })
    })
    await expect(streamMcpChatMessage({ message: '查看待审批' }, vi.fn())).resolves.toEqual(finalResponse)
    // 主动刷新在请求前完成，流式请求直接带新 token 成功，不再走 401 重试。
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('处理跨字节中文、拆开的 CRLF 和同包多事件，done 前已交付增量', async () => {
    let producer!: ReadableStreamDefaultController<Uint8Array>
    const stream = new ReadableStream<Uint8Array>({ start(controller) { producer = controller } })
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } }))
    let resolveDelta!: () => void
    const deltaReceived = new Promise<void>((resolve) => { resolveDelta = resolve })
    const events: string[] = []
    const result = streamMcpChatMessage({ message: '查看待审批' }, (event) => {
      events.push(event.type)
      if (event.type === 'delta') { expect(event.data.text).toBe('你好世界'); resolveDelta() }
    })
    const bytes = new TextEncoder().encode(frame('ping', {}) + frame('delta', { text: '你好世界' }))
    for (const byte of bytes) producer.enqueue(new Uint8Array([byte]))
    await deltaReceived
    expect(events).toEqual(['delta'])
    producer.enqueue(new TextEncoder().encode(frame('done', finalResponse)))
    producer.close()
    await expect(result).resolves.toEqual(finalResponse)
  })

  it('无 done 的断流报错，不自动重放已执行的 POST', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(frame('delta', { text: '部分回答' }), {
      headers: { 'Content-Type': 'text/event-stream' },
    }))
    const onEvent = vi.fn()
    await expect(streamMcpChatMessage({ message: '新增客户：测试' }, onEvent)).rejects.toThrow('连接已中断')
    expect(onEvent).toHaveBeenCalledWith({ type: 'delta', data: { text: '部分回答' } })
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('保存失败事件转换为可见错误，不报告成功', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(frame('error', { message: '结果保存失败' }), {
      headers: { 'Content-Type': 'text/event-stream' },
    }))
    await expect(streamMcpChatMessage({ message: '查看待审批' }, vi.fn())).rejects.toThrow('结果保存失败')
  })

  it('桌面客户端运行时在请求头和请求体携带 DESKTOP 标识与 mode', async () => {
    ;(window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__ = {}
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const request = input as Request
      expect(request.headers.get('X-Sales-Agent-Client')).toBe('DESKTOP')
      const body = JSON.parse(await request.text())
      expect(body.channel).toBe('DESKTOP')
      expect(body.mode).toBe('AGENT')
      return new Response(frame('done', finalResponse), { headers: { 'Content-Type': 'text/event-stream' } })
    })
    await expect(streamMcpChatMessage({ message: '查客户', mode: 'AGENT' }, vi.fn())).resolves.toEqual(finalResponse)
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('识别 client_tool_request 挂起帧并支持 resumeDesktopAgentRun 接力完成', async () => {
    ;(window as Window & { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__ = {}
    const pendingClientReq = {
      runId: 'run-1',
      callId: 'call-1',
      conversationId: 'c1',
      step: 1,
      maxSteps: 20,
      toolName: 'desktop.docx_fill_template',
      arguments: { sourcePath: 'C:\\Docs\\报价模板.docx' },
      riskLevel: 'HIGH',
      thought: '填充报价单并自动在 Word 打开',
      expiresAt: '2026-12-17T03:00:00Z',
    }
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const req = input as Request
      if (req.url.endsWith('/desktop-runs/run-1/resume')) {
        const body = JSON.parse(await req.text())
        expect(body.callId).toBe('call-1')
        expect(body.status).toBe('SUCCEEDED')
        return new Response(frame('done', finalResponse), { headers: { 'Content-Type': 'text/event-stream' } })
      }
      return new Response(frame('client_tool_request', pendingClientReq), { headers: { 'Content-Type': 'text/event-stream' } })
    })

    const step1 = await streamMcpChatStep({ message: '填报价单', mode: 'AGENT' }, vi.fn())
    expect(step1).toEqual({ kind: 'client_tool_request', request: pendingClientReq })

    const step2 = await resumeDesktopAgentRun('run-1', {
      callId: 'call-1',
      status: 'SUCCEEDED',
      summary: '已生成并打开 Word',
      output: { openedInLocalApp: true },
    }, vi.fn())
    expect(step2).toEqual({ kind: 'done', response: finalResponse })
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
})
