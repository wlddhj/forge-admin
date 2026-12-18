import { request } from '@/utils/request'
import type { MemoryId, MemoryScope, MemorySetting } from './memory'

/** 键包含目标类型与稳定主键，仅在服务端返回的可选目录中解析。 */
export interface AssistantTarget { key: string; name: string }

/** 未授权记忆时不返回其开关，失权时不返回旧目标详情。 */
export interface AssistantProfile {
  targetKey: string | null
  unavailable: boolean
  revision: number
  methodEpoch: number
  targets: AssistantTarget[]
  memory: MemorySetting | null
}

/** 方法只附加到下一次交互请求。重置后旧选择无效。 */
export interface MethodSelection { methodId: MemoryId; methodEpoch: number }

/** 普通对话与 Agent 运行编号可能相同，永远只传一种。 */
export type TurnKey = { runId: MemoryId } | { replyId: MemoryId }
export interface AssistantTurn {
  memories: { scopeType: MemoryScope; content: string }[]
  method: { id: MemoryId; title: string; instructions: string } | null
}

const base = '/ai/assistant'

/** 所有设置均由当前身份和租户确定，客户端不能指定所有人。 */
export const assistantApi = {
  /** 获取可用目标及当前设置，不自动创建对话。 */
  setting: () => request.get<AssistantProfile>(base + '/setting', { silent: true }).then(r => r.data),
  /** 空键恢复系统默认，旧版本不能覆盖别处的变更。 */
  change: (targetKey: string | null, revision: number) => request.put(base + '/setting', { targetKey, revision }),
  /** 在一个事务内重置助手设置和有权管理的记忆开关。 */
  reset: (revision: number, memoryRevision?: number) => request.post(base + '/reset', { revision, memoryRevision }),
  /** 只读本次对话仍有效的参考内容。 */
  turn: (params: TurnKey) => request.get<AssistantTurn>(base + '/turn', { params, silent: true }).then(r => r.data)
}
