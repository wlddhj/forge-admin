/**
 * 项目立项（业务模块接入工作流示例）
 */
export interface ProjectItem {
  /** 业务ID（全局 Jackson 将 Long 序列化为字符串） */
  id: string
  projectName: string
  totalAmount?: number
  bizUser?: string
  deptName?: string
  remark?: string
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

export interface ProjectSubmitRequest {
  projectName: string
  totalAmount?: number
  bizUser?: string
  deptName?: string
  remark?: string
  /** 显式流程标题（可选，非空覆盖模型标题规则） */
  title?: string
}
