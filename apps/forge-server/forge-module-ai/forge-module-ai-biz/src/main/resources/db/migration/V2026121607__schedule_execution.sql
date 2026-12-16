-- 3A+ 统一调度。无参数，在完成 3A 的当前库新增通用任务执行流水与展示字典，保留已有 Cron、岗位及草稿。
CREATE TABLE IF NOT EXISTS ai_agent_job_execution (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '执行编号',
    tenant_id bigint NOT NULL COMMENT '业务租户编号',
    job_id bigint NOT NULL COMMENT '原 AI 定时任务编号',
    requester_id bigint NOT NULL COMMENT '手动触发用户，Quartz 为 0，不用于模型执行身份',
    window_time datetime NOT NULL COMMENT '上海时间触发窗口，精确到秒，重试沿用原窗口',
    attempt_no int NOT NULL COMMENT '窗口内从 1 开始的尝试序号',
    trigger_type varchar(16) NOT NULL COMMENT '触发类型 MANUAL、SCHEDULE、RETRY',
    state varchar(24) NOT NULL COMMENT '排队、运行、成功、失败、取消、跳过或移交审批',
    run_id bigint DEFAULT NULL COMMENT 'Agent 运行编号，启动前为空',
    deadline_time datetime NOT NULL COMMENT '排队或运行截止，超时禁止自动重放',
    finish_time datetime DEFAULT NULL COMMENT '调度尝试结束时间',
    message varchar(200) DEFAULT NULL COMMENT '状态说明，不含输入模板或模型输出',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_job_window (tenant_id, job_id, window_time, attempt_no),
    KEY idx_job_state (tenant_id, job_id, state),
    KEY idx_job_history (tenant_id, job_id, id),
    KEY idx_dispatch (state, deleted, deadline_time),
    KEY idx_run (tenant_id, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 定时任务执行流水';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('Agent 任务触发方式', 'ai_job_trigger', 1, 1),
('Agent 任务执行状态', 'ai_job_execution_state', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_job_trigger' kind, '手动执行' title, 'MANUAL' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_job_trigger', '定时执行', 'SCHEDULE', 2, 'info'
    UNION ALL SELECT 'ai_job_trigger', '失败重试', 'RETRY', 3, 'warning'
    UNION ALL SELECT 'ai_job_execution_state', '排队中', 'QUEUED', 1, 'info'
    UNION ALL SELECT 'ai_job_execution_state', '执行中', 'RUNNING', 2, 'primary'
    UNION ALL SELECT 'ai_job_execution_state', '已完成', 'SUCCEEDED', 3, 'success'
    UNION ALL SELECT 'ai_job_execution_state', '失败', 'FAILED', 4, 'danger'
    UNION ALL SELECT 'ai_job_execution_state', '已取消', 'CANCELLED', 5, 'info'
    UNION ALL SELECT 'ai_job_execution_state', '已跳过', 'SKIPPED', 6, 'warning'
    UNION ALL SELECT 'ai_job_execution_state', '已转人工审批', 'WAITING_APPROVAL', 7, 'warning'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);
