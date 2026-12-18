import type { MethodSelection } from '@/api/ai/assistant'

interface Start {
  ticket: string
  owner: string
  method?: MethodSelection
}
let pending: Start | undefined

/** 站内跳转只携带一次性标记。地址栏或刷新不能直接指定个人方法，正文不写入路由或本地存储。 */
export function prepareStart(owner: string, method?: MethodSelection) {
  const ticket = crypto.getRandomValues(new Uint32Array(4)).join('-')
  pending = { ticket, owner, method }
  return { path: '/ai/chat', query: { aiAssistant: ticket } }
}

/** 仅原账号、租户可消费，目标页面还会复查权限、重置版本和方法有效性。 */
export function takeStart(ticket: unknown, owner: string) {
  if (!pending || ticket !== pending.ticket) return
  const start = pending
  pending = undefined
  if (start.owner === owner) return start
}
