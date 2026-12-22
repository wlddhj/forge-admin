import { request } from '@/utils/request'

/** 后端从当前流程表单核准的静态控件。单选展示名称，回填时保留原选项的编码类型。 */
export interface AssistField {
  key: string
  label: string
  type: 'text' | 'number' | 'date' | 'choice'
  required: boolean
  options: { label: string; value: string | number }[]
  maxLength: number
}

/** 该部署的授权快照。表单调整后旧授权失效，需重新选择字段。 */
export interface AssistSettings {
  version: string
  schema: { fields: AssistField[]; skipped: string[] }
  selected: string[]
  stale: boolean
}

/** 通过原文核验的候选值，可由本人编辑。 */
export interface AssistSuggestion {
  field: AssistField
  quote: string
  value: string
}

/** 仅本轮可用，未提取的字段需结合用户已填内容判断是否缺失。 */
export interface AssistPreview {
  version: string
  runId?: string
  suggestions: AssistSuggestion[]
  missing: AssistField[]
  skipped: string[]
  message?: string
}

const path = (id: string) => '/workflow/process-definition/' + encodeURIComponent(id) + '/form-assist'

/** 工作流发起页的智能填表服务。授权配置与本人操作使用不同权限。 */
export const formAssistApi = {
  /** 读取指定部署的最新字段范围，不调用模型。 */
  settings: (id: string) => request.get<AssistSettings>(path(id)).then(res => res.data),
  /** 通过旧版本校验后保存字段编码，空列表停用。 */
  configure: (id: string, version: string, fields: string[]) =>
    request.put(path(id), { version, fields }),
  /** 仅显式提取时发送用户说明，不上传已有值。取消后丢弃响应。 */
  suggest: (id: string, formVersion: string, text: string, signal: AbortSignal) =>
    request.post<AssistPreview>(path(id) + '/suggest', { formVersion, text },
      { signal, silent: true, timeout: 35000 }).then(res => res.data),
  /** 重新检查权限及选中值的合法性。结果只用于本地控件，绝不提交流程。 */
  check: (id: string, version: string, values: Record<string, string>, signal: AbortSignal) =>
    request.post<{ values: Record<string, string | number> }>(path(id) + '/check', { version, values },
      { signal, silent: true }).then(res => res.data.values)
}
