import type { CreationTrialFailure } from '@/api/ai/agentCreation'

/** 错误区只展示安全文案和当前预览对应的用量。预检拒绝和网络异常没有可确认的模型计数。 */
export interface TrialFeedback {
  message: string
  usage?: CreationTrialFailure
}

/** 统一处理业务码及请求层错误。勿把异常正文、模型返回的部分文本或地址直接展示给操作者。 */
export function creationTrialFeedback(error: unknown, fingerprint: string): TrialFeedback {
  const failure = error as { code?: number | string; data?: CreationTrialFailure; response?: { status?: number } } | null
  const code = failure?.response?.status ?? failure?.code
  const usage = failure?.data
  if (usage?.fingerprint && usage.fingerprint !== fingerprint) {
    return { message: '试跑结果与当前配置不一致，请刷新预览后再试跑。' }
  }
  if (usage?.fingerprint === fingerprint) {
    switch (usage.reason) {
      case 'OUTPUT_LIMIT':
        return { usage, message: '回答达到输出上限，已被截断。推理也可能占用输出额度，请精简样例或要求模型简短回答。' }
      case 'EMPTY_OUTPUT':
        return {
          usage,
          message: usage.outputTokens != null && usage.outputTokens >= usage.maxTokens
            ? '输出额度已用满，未收到正文。推理可能占用了全部额度，请精简样例或切换模型。'
            : '模型没有返回回答正文。请调整样例或切换模型。'
        }
      case 'TIMEOUT':
        return { usage, message: '模型响应超时。请缩短样例或切换模型后再试。' }
      case 'UPSTREAM_FAILURE':
        return { usage, message: '模型请求失败。请检查模型服务是否可用，或切换模型。' }
    }
  }
  switch (code) {
    case 401: return { message: '登录已过期，请重新登录后再试跑。' }
    case 403: return { message: '没有当前租户的试跑权限，请检查租户选择和 Agent 配置、运行及试跑权限。' }
    case 409: return { message: '配置或授权已变化，请刷新预览并重新核对后再试跑。' }
    case 400: return { message: '试跑参数无效，请核对配置和样例。' }
    case 429: return { message: '试跑受到用量限制，请核对租户和模型预算。' }
    case 503: return { message: '模型服务或用量预留暂不可用，请稍后再试。' }
    case 504:
    case 'ECONNABORTED':
    case 'ETIMEDOUT':
      return { message: '等待试跑结果超时，模型可能已产生用量。请先核对成本账单。' }
    case 'ERR_NETWORK':
      return { message: '网络连接中断，未能确认试跑结果。请先核对成本账单。' }
    default: return { message: '未能确认试跑结果，请先核对成本账单和模型状态。' }
  }
}
