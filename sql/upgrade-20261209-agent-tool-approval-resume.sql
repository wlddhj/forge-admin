-- 持久化对话及团队的工具审批恢复任务。升级存量库前停止旧版审批执行者。
CREATE TABLE IF NOT EXISTS ai_agent_approval_resume (
    todo_id BIGINT NOT NULL COMMENT '触发恢复的原审批待办ID',
    run_id BIGINT NOT NULL COMMENT '所属对话或团队运行ID',
    tenant_id BIGINT NOT NULL COMMENT '任务租户ID',
    approved TINYINT NOT NULL COMMENT '审批决定，1 通过，0 驳回',
    legacy_unverified TINYINT NOT NULL DEFAULT 0 COMMENT '旧版工具执行状态无法核验',
    status VARCHAR(16) NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED 待领取，RUNNING 持租约执行',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已领取次数',
    lease_token VARCHAR(36) DEFAULT NULL COMMENT '当前执行者令牌',
    lease_expire_time DATETIME DEFAULT NULL COMMENT '允许其他节点接手的时间',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '入队时间',
    PRIMARY KEY (todo_id),
    KEY idx_approval_resume_ready (status, lease_expire_time, todo_id),
    KEY idx_approval_resume_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent工具审批恢复队列';

-- 仅补录旧版本卡在执行中的普通工具审批。旧工具可能已发出，工作线程按未知状态安全收尾。
INSERT INTO ai_agent_approval_resume (todo_id, run_id, tenant_id, approved, legacy_unverified)
SELECT latest.todo_id, r.id, r.tenant_id, IF(t.status = 'APPROVED', 1, 0), 1
FROM ai_agent_run r
JOIN (
    SELECT run_id, tenant_id, MAX(id) AS todo_id FROM ai_agent_todo
    WHERE deleted = 0 AND approver_ids IS NULL AND status IN ('APPROVED', 'REJECTED')
    GROUP BY run_id, tenant_id
) latest ON latest.run_id = r.id AND latest.tenant_id = r.tenant_id
JOIN ai_agent_todo t ON t.id = latest.todo_id
LEFT JOIN ai_agent_approval_resume a ON a.todo_id = t.id
WHERE r.deleted = 0 AND r.status = 'RUNNING' AND r.trigger_type <> 'BUSINESS' AND a.todo_id IS NULL;
