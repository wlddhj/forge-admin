import type { BotCapabilities } from '@/api/ai/bot'
import { hasPermission } from '@/directives/permission'

/** 绑定服务身份单独授权，岗位编辑权限不能代替服务管理权限。 */
export const canBindIdentity = () =>
  ['ai:bot:query', 'ai:bot:identity', 'ai:mcp:query', 'ai:mcp:manage'].every(code => hasPermission(code))

/** 模板不可用时只允许查看摘要和停止已有任务。自动、手动执行和结果读取共用服务调用权限。 */
export function canRunBot(capabilities?: BotCapabilities | null) {
  return !!capabilities && hasPermission('ai:bot:run') && hasPermission('ai:agent:run')
    && (!capabilities.serviceIdentity || (canBindIdentity() && hasPermission('ai:mcp:debug')))
}
