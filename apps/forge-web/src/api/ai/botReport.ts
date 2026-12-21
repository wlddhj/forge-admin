import request from '@/utils/request'
import type { BotId } from './bot'

/** 已通过当前岗位选人校验的成员。只展示可见目录中的昵称和编号。 */
export interface ReportMember {
  id: BotId
  nickname: string | null
}

/** 负责人不能审批自己的汇报。常规接收和升级接收共用同一资格。 */
export interface ReportCandidates {
  reviewers: ReportMember[]
  recipients: ReportMember[]
}

/** 手动提审只传审批人和接收人，长整型编号在浏览器内保持原精度。 */
export interface ReportSubmit {
  reviewerId: BotId
  recipientId: BotId
}

/** 周期规则。关闭时清除人选。阈值按模板声明的业务指标计算，达到后改投升级接收人。 */
export interface ReportRule {
  revision: number
  enabled: boolean
  reviewerId: BotId | null
  recipientId: BotId | null
  threshold: number | null
  escalationId: BotId | null
}

/** 站内收发记录。两个时间字段均为秒级时间戳，未投递时 deliveredTime 为空。 */
export interface ReportSummary extends ReportSubmit {
  id: BotId
  executionId: BotId
  ownerId: BotId
  eventType: 'MANUAL' | 'SCHEDULE' | 'ESCALATED'
  state: 'NEW' | 'WAITING' | 'READY' | 'DONE' | 'REJECTED' | 'BLOCKED' | 'FAILED'
  approvalRunId: BotId | null
  createTime: number
  deliveredTime: number | null
}

const base = '/ai/bot'
const reports = base + '/reports'

/** 站内汇报和审批预览。审批决定沿用 Agent 人工待办。 */
export const botReportApi = {
  /** 按当前岗位和操作租户查询可选人员，保存时由后端再次核对权限。 */
  candidates: (id: BotId) => request.get<ReportCandidates>(base + '/' + id + '/report-candidates').then(r => r.data),
  /** 查询岗位规则和版本，不读取历史正文。 */
  rule: (id: BotId) => request.get<ReportRule>(base + '/' + id + '/report-rule').then(r => r.data),
  /** 仅暂停且没有在途巡检时可以保存，服务端验证版本。 */
  configure: (id: BotId, rule: ReportRule) => request.put<void>(base + '/' + id + '/report-rule', rule),
  /** 提交现有草稿，重复请求返回同一汇报编号。 */
  submit: (id: BotId, execution: BotId, data: ReportSubmit) =>
    request.post<BotId>(base + '/' + id + '/executions/' + execution + '/reports', data).then(r => r.data),
  /** 收件箱仅有实际送达的汇报，发件箱包含全部提审状态。 */
  list: (box: 'inbox' | 'outbox', pageNum: number, pageSize: number) =>
    request.get<{ list: ReportSummary[]; total: number | string }>(reports + '/' + box, { params: { pageNum, pageSize } }).then(r => r.data),
  /** 按已投递的汇报编号实时验权取正文。 */
  received: (id: BotId) => request.get<string>(reports + '/' + id).then(r => r.data),
  /** 仅指定审批人可以用待审批的运行编号查看正文。 */
  review: (runId: BotId) => request.get<string>(reports + '/review/' + runId).then(r => r.data)
}
