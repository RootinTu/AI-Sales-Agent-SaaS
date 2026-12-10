import { afterEach, describe, expect, it, vi } from 'vitest'
import { apiClient } from './axios-client'
import { streamCustomerServiceEvents, type CustomerServiceStreamEvent } from './customer-service-events'

afterEach(() => {
  vi.restoreAllMocks()
})

describe('streamCustomerServiceEvents', () => {
  it('parses connected, ping, and message SSE frames across chunks', async () => {
    const encoder = new TextEncoder()
    const chunks = [
      'event: connected\ndata: {"status":"ok"}\n\nevent: ping\ndata: {}\n\n',
      'event: message\ndata: {"channel":"TELEGRAM","conversationId":"conv-9",',
      '"eventType":"INBOUND_MESSAGE","timestamp":"2026-12-10T08:00:00Z"}\n\n',
    ]
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        for (const chunk of chunks) {
          controller.enqueue(encoder.encode(chunk))
        }
        controller.close()
      },
    })

    vi.spyOn(apiClient, 'get').mockResolvedValue({
      headers: { 'content-type': 'text/event-stream' },
      data: stream,
    } as never)

    const received: CustomerServiceStreamEvent[] = []
    const states: boolean[] = []
    const controller = new AbortController()

    await streamCustomerServiceEvents(
      (event) => received.push(event),
      (connected) => states.push(connected),
      controller.signal,
    )

    expect(states).toContain(true)
    expect(states.at(-1)).toBe(false)
    expect(received).toEqual([
      {
        channel: 'TELEGRAM',
        conversationId: 'conv-9',
        eventType: 'INBOUND_MESSAGE',
        timestamp: '2026-12-10T08:00:00Z',
      },
    ])
  })
})
