/**
 * 数据字典类型常量
 * 统一维护所有数据字典类型
 */
export const DICT_TYPE = {
  /** 项目立项审批状态 */
  DEMO_PROJECT_STATUS: 'demo_project_status',

  /** 用户状态：0=禁用 1=正常 */
  SYS_NORMAL_DISABLE: 'sys_normal_disable',

  /** 通用是否标记，1 表示是，0 表示否。 */
  SYS_YES_NO: 'sys_yes_no',

  /** 用户性别：0=男 1=女 2=未知 */
  SYS_USER_SEX: 'sys_user_sex',

  /** 显示隐藏：0=隐藏 1=显示 */
  SYS_SHOW_HIDE: 'sys_show_hide',

  /** 任务状态：0=正常 1=暂停 2=完成 */
  SYS_JOB_STATUS: 'sys_job_status',

  /** 任务分组 */
  SYS_JOB_GROUP: 'sys_job_group',

  /** 通知类型 */
  SYS_NOTICE_TYPE: 'sys_notice_type',

  /** 通知状态 */
  SYS_NOTICE_STATUS: 'sys_notice_status',

  /** 通用状态：0=失败 1=成功（登录状态等） */
  SYS_COMMON_STATUS: 'sys_common_status',

  /** 文件存储类型 */
  SYS_STORAGE_TYPE: 'sys_storage_type',

  /** 成功/失败：0=失败 1=成功（与 sys_common_status 相同） */
  SYS_SUCCESS_FAIL: 'sys_common_status',

  /** 数据权限范围 */
  SYS_DATA_SCOPE: 'sys_data_scope',

  /** 配置参数类型 */
  SYS_CONFIG_TYPE: 'sys_config_type',

  /** 操作类型 */
  SYS_OPERATION_TYPE: 'sys_oper_type',

  /** 标签样式类型 */
  SYS_TAG_TYPE: 'sys_tag_type',

  /** 审批操作类型 */
  WF_ACTION_TYPE: 'wf_action_type',

  /** 流程紧急程度 */
  WF_URGENT: 'wf_urgent',

  /** 合同状态（ct_contract.status 0-4） */
  CONTRACT_STATUS: 'contract_status',
  /** 合同评审发现的风险等级 */
  CONTRACT_REVIEW_LEVEL: 'contract_review_level',

  /** AI模型类型 */
  AI_AGENT_RUN_STATUS: 'ai_agent_run_status',
  AI_TOOL_RISK: 'ai_tool_risk',
  /** Agent 工具审批策略，允许的选项和默认值由服务端按工具下发。 */
  AI_TOOL_APPROVAL: 'ai_tool_approval',
  /** 通用任务触发方式和调度执行状态。 */
  AI_JOB_TRIGGER: 'ai_job_trigger',
  AI_JOB_EXECUTION_STATE: 'ai_job_execution_state',
  /** 巡检岗位、触发、执行与预算流水。 */
  AI_BOT_STATE: 'ai_bot_state',
  AI_BOT_TRIGGER: 'ai_bot_trigger',
  AI_BOT_EXECUTION_STATE: 'ai_bot_execution_state',
  AI_BOT_BUDGET_STATE: 'ai_bot_budget_state',
  // 站内汇报事件、审批和投递状态
  AI_BOT_REPORT_EVENT: 'ai_bot_report_event',
  AI_BOT_REPORT_STATE: 'ai_bot_report_state',
  /** 长期记忆的可见范围与个人采纳历史。 */
  AI_MEMORY_SCOPE: 'ai_memory_scope',
  AI_MEMORY_ACTION: 'ai_memory_action',
  /** 经验候选的审阅结果和受控驳回原因。 */
  AI_APPLICATION_CATEGORY: 'ai_application_category',
  /** 自动化计划类型，同一任务的多次执行仍使用 AI_TASK_SOURCE。 */
  AI_AUTOMATION_KIND: 'ai_automation_kind',
  AI_TASK_SOURCE: 'ai_task_source',
  AI_TASK_STATE: 'ai_task_state',
  AI_MCP_TOOL: 'ai_mcp_tool',
  AI_MCP_RESULT: 'ai_mcp_result',
  AI_COST_STATE: 'ai_cost_state',
  AI_COST_USAGE: 'ai_cost_usage',
  AI_COST_SOURCE: 'ai_cost_source',
  AI_EVALUATION_FACTOR: 'ai_evaluation_factor',
  AI_EVALUATION_OUTCOME: 'ai_evaluation_outcome',
  AI_EVALUATION_SIDE: 'ai_evaluation_side',
  AI_EVALUATION_VERDICT: 'ai_evaluation_verdict',
  AI_EVALUATION_PILOT: 'ai_evaluation_pilot',
  AI_TASK_EVENT_KIND: 'ai_task_event_kind',
  AI_EXPERIENCE_STATE: 'ai_experience_state',
  AI_CONTRIBUTION_STATE: 'ai_contribution_state',
  AI_EXPERIENCE_REASON: 'ai_experience_reason',
  AI_SKILL_STATE: 'ai_skill_state',
  AI_SKILL_ACTION: 'ai_skill_action',
  AI_AGENT_TODO_STATUS: 'ai_agent_todo_status',
  AI_MODEL_TYPE: 'ai_model_type',
  /** 人工启停状态，0 停用，1 启用。 */
  AI_MODEL_STATUS: 'ai_model_status',
  /** 独立于人工启停的连接探测结果，0 未探测，1 正常，2 异常。 */
  AI_MODEL_HEALTH_STATUS: 'ai_model_health_status'
} as const
