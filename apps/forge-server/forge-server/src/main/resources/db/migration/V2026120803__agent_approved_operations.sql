-- 存量待办保持原审批权限；新增业务待办在同一事务内绑定候选人和命令。
SET @agent_todo_column = IF(EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
      AND table_name = 'ai_agent_todo' AND column_name = 'approver_ids'
), 'SELECT 1', 'ALTER TABLE ai_agent_todo ADD COLUMN approver_ids JSON DEFAULT NULL COMMENT ''业务指定候选审批人'' AFTER status');
PREPARE agent_todo_stmt FROM @agent_todo_column;
EXECUTE agent_todo_stmt;
DEALLOCATE PREPARE agent_todo_stmt;

CREATE TABLE IF NOT EXISTS ai_agent_operation (
    run_id BIGINT NOT NULL COMMENT '运行ID，也是本地命令幂等键',
    tenant_id BIGINT NOT NULL COMMENT '业务租户',
    agent_code VARCHAR(50) NOT NULL COMMENT '业务定义编码',
    command_version INT NOT NULL COMMENT '冻结命令版本',
    resource_type VARCHAR(80) NOT NULL COMMENT '资源类型',
    resource_id VARCHAR(128) NOT NULL COMMENT '服务端绑定的资源标识',
    source VARCHAR(80) NOT NULL COMMENT '业务来源',
    requester_id BIGINT NOT NULL COMMENT '发起人',
    approver_id BIGINT DEFAULT NULL COMMENT '通过的审批人',
    command_json JSON NOT NULL COMMENT '已批准时原样执行的参数快照',
    status VARCHAR(16) NOT NULL COMMENT 'WAITING/READY/DONE/FAILED/REJECTED',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已失败次数',
    next_attempt DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最早可领取时间',
    PRIMARY KEY (run_id),
    KEY idx_operation_ready (status,next_attempt,run_id),
    CONSTRAINT fk_ai_operation_run FOREIGN KEY (run_id) REFERENCES ai_agent_run(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent审批写操作';

-- 运行及待办页面共用系统字典，按类型和值补缺以保留现有展示配置。
INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('Agent运行状态', 'ai_agent_run_status', 1, 1), ('Agent待办状态', 'ai_agent_todo_status', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_agent_run_status' kind, '运行中' label, 'RUNNING' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_agent_run_status', '待确认', 'WAITING_APPROVAL', 2, 'warning'
    UNION ALL SELECT 'ai_agent_run_status', '成功', 'SUCCEEDED', 3, 'success'
    UNION ALL SELECT 'ai_agent_run_status', '失败', 'FAILED', 4, 'danger'
    UNION ALL SELECT 'ai_agent_run_status', '结果格式无效', 'INVALID_OUTPUT', 5, 'danger'
    UNION ALL SELECT 'ai_agent_run_status', '已取消', 'CANCELLED', 6, 'info'
    UNION ALL SELECT 'ai_agent_todo_status', '待处理', 'PENDING', 1, 'warning'
    UNION ALL SELECT 'ai_agent_todo_status', '已通过', 'APPROVED', 2, 'success'
    UNION ALL SELECT 'ai_agent_todo_status', '已驳回', 'REJECTED', 3, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data existing
    WHERE existing.dict_type = d.kind AND existing.dict_value = d.val AND existing.deleted = 0
);
