import { useEffect, useRef, useState } from 'react'
import { apiClient } from './axios-client'

export type CustomerServiceChannel = 'TELEGRAM' | 'FEISHU'

export interface CustomerServiceStreamEvent {
  channel: CustomerServiceChannel
  conversationId: string
  eventType: string
  timestamp: string
}

/**
 * 复用 Axios（fetch adapter）订阅智能客服单机 SSE 实时事件流，
 * 自动携带 JWT 鉴权头、支持 401 自动刷新与桌面端/Web 端统一基址。
 */
export async function streamCustomerServiceEvents(
  onMessage: (event: CustomerServiceStreamEvent) => void,
  onConnectedChange: (connected: boolean) => void,
  signal: AbortSignal,
): Promise<void> {
  let reader: ReadableStreamDefaultReader<Uint8Array> | undefined
  try {
    const response = await apiClient.get<ReadableStream<Uint8Array>>('/api/v1/customer-service/events', {
      responseType: 'stream',
      headers: { Accept: 'text/event-stream' },
      timeout: 0,
      signal,
    })
    if (!String(response.headers['content-type'] ?? '').includes('text/event-stream') || !response.data?.getReader) {
      return
    }
    reader = response.data.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    onConnectedChange(true)

    while (!signal.aborted) {
      const { value, done } = await reader.read()
      buffer += decoder.decode(value, { stream: !done })
      let separator: RegExpExecArray | null
      while ((separator = /\r?\n\r?\n/.exec(buffer))) {
        const frame = buffer.slice(0, separator.index)
        buffer = buffer.slice(separator.index + separator[0].length)
        const lines = frame.split(/\r?\n/)
        const eventName = lines.find((line) => line.startsWith('event:'))?.slice(6).trim() || 'message'
        const data = lines
          .filter((line) => line.startsWith('data:'))
          .map((line) => line.slice(5).replace(/^ /, ''))
          .join('\n')
        if (eventName === 'connected') {
          onConnectedChange(true)
          continue
        }
        if (eventName === 'ping' || !data) {
          continue
        }
        if (eventName === 'message') {
          try {
            const parsed = JSON.parse(data) as CustomerServiceStreamEvent
            if (parsed && parsed.channel) {
              onMessage(parsed)
            }
          } catch {
            // 忽略单帧异常 JSON，保持长连接不中断
          }
        }
      }
      if (buffer.length > 512_000) {
        buffer = ''
      }
      if (done) {
        break
      }
    }
  } finally {
    onConnectedChange(false)
    await reader?.cancel().catch(() => undefined)
    reader?.releaseLock()
  }
}

export function useCustomerServiceEvents(options: {
  enabled: boolean
  channel: CustomerServiceChannel
  onMessage: (event: CustomerServiceStreamEvent) => void
}) {
  const { enabled, channel, onMessage } = options
  const active = enabled && import.meta.env.MODE !== 'test'
  const [connected, setConnected] = useState(false)
  const onMessageRef = useRef(onMessage)

  useEffect(() => {
    onMessageRef.current = onMessage
  }, [onMessage])

  useEffect(() => {
    if (!active) {
      return
    }
    let cancelled = false
    let retryDelayMs = 2_000
    let reconnectTimer: number | undefined
    let activeController: AbortController | null = null

    const connect = async () => {
      if (cancelled) return
      activeController = new AbortController()
      let established = false
      try {
        await streamCustomerServiceEvents(
          (event) => {
            if (event.channel === channel) {
              onMessageRef.current(event)
            }
          },
          (isConnected) => {
            if (cancelled) return
            if (isConnected) {
              established = true
              retryDelayMs = 2_000
            }
            setConnected(isConnected)
          },
          activeController.signal,
        )
      } catch {
        // 断线或超时后自动退避重连，期间页面回退 15 秒轮询兜底
      } finally {
        if (!cancelled) {
          setConnected(false)
          const delay = established ? 2_000 : retryDelayMs
          retryDelayMs = Math.min(retryDelayMs * 2, 30_000)
          reconnectTimer = window.setTimeout(() => {
            void connect()
          }, delay)
        }
      }
    }

    void connect()

    return () => {
      cancelled = true
      if (reconnectTimer !== undefined) {
        window.clearTimeout(reconnectTimer)
      }
      activeController?.abort()
    }
  }, [active, channel])

  return { connected: active && connected }
}
