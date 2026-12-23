/** 立项提交和单据查询共用的业务字段。 */
interface ProjectFields {
  projectName: string
  totalAmount?: number
  /** 立项日期，格式为 YYYY-MM-DD。 */
  projectDate?: string
  /** 开标日期时间，使用秒级时间戳。 */
  bidOpeningTime?: number
  /** 参标单位数，0 表示没有单位参标。 */
  bidderCount?: number
  bizUser?: string
  deptName?: string
  remark?: string
}

/** 立项列表及详情，包含工作流状态和当前用户的操作权限。 */
export interface ProjectItem extends ProjectFields {
  /** 业务ID（全局 Jackson 将 Long 序列化为字符串） */
  id: string
  processInstanceId?: string
  /** 流程编号（发起回写） */
  processNo?: string
  /** 列表查询时的当前节点和本人待办提示。 */
  currentNodeName?: string
  pendingForMe?: boolean
  approveStatus: 'APPROVING' | 'APPROVED' | 'REJECTED' | 'CANCELED'
  approveStatusName: string
  /** 审批完成时间（终态事件回写） */
  approveTime?: string
  createBy?: string
  createTime?: string
  cancelable?: boolean
}

/** 提交立项并发起审批的请求。 */
export interface ProjectSubmitRequest extends ProjectFields {
  /** 显式流程标题（可选，非空覆盖模型标题规则） */
  title?: string
}
