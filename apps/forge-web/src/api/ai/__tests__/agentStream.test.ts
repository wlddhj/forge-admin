import { afterEach, expect, it, vi } from 'vitest'
import { streamAgentChat } from '../agent'

vi.mock('@/utils/request', () => ({ default: {}, request: {} }))

afterEach(() => {
  vi.unstubAllGlobals()
})

it('Agent 流分片跨中文字符，网关关闭前未补换行也只处理一次完整终态', async () => {
  const bytes = new TextEncoder().encode(
    'data: {"event":"TOOL_PROGRESS","data":{"seq":3,"phase":"工具查询"}}\r\n\r\n' +
    'data: {"event":"FINAL","data":{"runId":"9007199254740993","answer":"完成"}}'
  )
  const fetch = vi.fn(async () => new Response(new ReadableStream({
    start(controller) {
      for (const byte of bytes) controller.enqueue(Uint8Array.of(byte))
      controller.close()
    }
  })))
  vi.stubGlobal('fetch', fetch)
  const receive = vi.fn()
  const fail = vi.fn()
  await streamAgentChat({ content: '进度' }, receive, fail)
  expect(fetch).toHaveBeenCalledTimes(1)
  expect(fail).not.toHaveBeenCalled()
  expect(receive.mock.calls).toEqual([
    [{ event: 'TOOL_PROGRESS', data: { seq: 3, phase: '工具查询' } }],
    [{ event: 'FINAL', data: { runId: '9007199254740993', answer: '完成' } }]
  ])
})
