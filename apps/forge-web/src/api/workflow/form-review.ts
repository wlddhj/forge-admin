import { request } from '@/utils/request'

/** 仅当前待办版本有效的证据，序号不对应业务主键或表单变量。 */
export interface ReviewField {
  slot: number
  label: string
  value: string
  selectable: boolean
}

/** 每项提示均能在本次审核材料中展开查看原值。 */
export interface ReviewNote {
  text: string
  slots: number[]
}

/** 本地核对与模型建议分开。无追问或缺项时意见可为空。 */
export interface FormReview {
  version: string
  fields: ReviewField[]
  findings: ReviewNote[]
  summarySlots: number[]
  questions: ReviewNote[]
  opinion: string
  runId?: string
  message?: string
}

const path = (id: string) => '/workflow/task/' + encodeURIComponent(id) + '/form-review'

/** 处理任务中的只读审核，不携带意见、附件或客户端自定义的材料内容。 */
export const formReviewApi = {
  /** 只运行本地规则，不计模型用量。 */
  inspect: (id: string, signal: AbortSignal) =>
    request.get<FormReview>(path(id), { signal, silent: true }).then(res => res.data),
  /** 由服务端重新读取勾选范围。 */
  analyze: (id: string, version: string, slots: number[], signal: AbortSignal) =>
    request.post<FormReview>(path(id) + '/analyze', { version, slots },
      { signal, silent: true, timeout: 35000 }).then(res => res.data),
  /** 在采用前确认仍由本人办理且材料没变，不提交任务。 */
  check: (id: string, version: string, signal: AbortSignal) =>
    request.post<boolean>(path(id) + '/check', { version }, { signal, silent: true }).then(res => res.data)
}
