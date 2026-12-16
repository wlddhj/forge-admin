/** 任务和岗位使用独立的长整型编号，传输时保留原值。 */
export type ScheduleId = number | string

/** 调度尝试。三个时间均为秒级时间戳，移交审批后状态和结束时间跟随原运行，等待和恢复期间没有结束时间。 */
export interface ExecutionSummary {
  id: ScheduleId
  windowTime: number
  createTime: number
  finishTime: number | null
  attemptNo: number
  /** 审批已接手的通用任务只读，恢复至执行中也不允许从调度入口取消。 */
  approvalHandoff?: boolean
  /** 最近一轮待办的状态。运行正常结束也可能是对驳回结论的说明。 */
  approvalStatus?: 'PENDING' | 'APPROVED' | 'REJECTED' | null
  /** 只有尚未产生下一次尝试且未移交审批的失败记录可重试，服务端跨页判断。 */
  retryable: boolean
  triggerType: 'SCHEDULE' | 'MANUAL' | 'RETRY'
  state: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | 'SKIPPED' | 'WAITING_APPROVAL'
  runId: ScheduleId | null
  /** 通用任务按每次执行单独核验明细权限。BOT 继续按个人归属查看。 */
  runReadable?: boolean
  message: string | null
}
