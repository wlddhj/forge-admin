import type { MemorySource } from '@/api/ai/memory'
import { hasPermission } from '@/directives/permission'

/** 普通对话要读取问题并调用模型，Agent 和团队共用运行权限。来源只允许二选一。 */
export function canSuggestMemory({ sourceRunId, sourceReplyId }: MemorySource) {
  if (!hasPermission('ai:memory:use')) return false
  if (sourceReplyId != null) {
    return sourceRunId == null && hasPermission('ai:chat:query') && hasPermission('ai:chat:create')
  }
  return sourceRunId != null && hasPermission('ai:agent:run')
}

/** 弹窗与长期记忆列表按来源类型展示编号，手动录入返回空串。 */
export function memorySourceLabel({ sourceRunId, sourceReplyId }: MemorySource) {
  if (sourceReplyId != null) return '来源回复 #' + sourceReplyId
  return sourceRunId != null ? '来源运行 #' + sourceRunId : ''
}
