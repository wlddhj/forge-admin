-- 3B BOT 汇报。无参数，选定已安装 3A+ 的业务库后手工执行。
-- 增加汇报规则、事件与站内投递记录、两类字典和三个操作权限。不会为旧岗位启用汇报或投递历史草稿。
CREATE TABLE IF NOT EXISTS ai_bot_report_rule (
    bot_id bigint NOT NULL COMMENT '岗位编号，一岗至多一条规则',
    tenant_id bigint NOT NULL COMMENT '业务租户',
    enabled tinyint NOT NULL DEFAULT 0 COMMENT '1 周期成功自动提审，0 关闭',
    reviewer_id bigint DEFAULT NULL COMMENT '指定审批人',
    recipient_id bigint DEFAULT NULL COMMENT '常规接收人',
    threshold int DEFAULT NULL COMMENT '首位积压达到此件数即升级，空表示不升级',
    escalation_id bigint DEFAULT NULL COMMENT '升级时替代常规接收人的用户',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (bot_id),
    KEY idx_rule_tenant (tenant_id, bot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 周期汇报规则';

-- 巡检尝试编号是稳定事件标识。审批命令和待办复用 ai_agent_operation、ai_agent_todo。
-- delivered_time 与命令完成在同一事务提交，接收箱仅显示已投递记录。正文只保存在原巡检记录。
CREATE TABLE IF NOT EXISTS ai_bot_report (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '站内汇报编号',
    tenant_id bigint NOT NULL COMMENT '业务租户',
    bot_id bigint NOT NULL COMMENT '岗位编号',
    execution_id bigint NOT NULL COMMENT '成功巡检事件编号',
    revision int NOT NULL COMMENT '产生事件时的岗位版本',
    event_type varchar(16) NOT NULL COMMENT '手动提交、周期完成或积压升级',
    owner_id bigint NOT NULL COMMENT '发起人，即岗位负责人',
    reviewer_id bigint NOT NULL COMMENT '指定审批人',
    recipient_id bigint NOT NULL COMMENT '实际接收人',
    draft_hash char(64) NOT NULL COMMENT '原草稿的 SHA-256 指纹',
    blocked tinyint NOT NULL DEFAULT 0 COMMENT '1 提审前授权或来源失效',
    approval_run_id bigint DEFAULT NULL COMMENT '独立的审批执行编号，未提审时为空',
    delivered_time datetime DEFAULT NULL COMMENT '首次投递时间，为空时对接收人不可见',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_recipient (tenant_id, execution_id, recipient_id),
    UNIQUE KEY uk_approval (tenant_id, approval_run_id),
    KEY idx_prepare (blocked, deleted, approval_run_id, id),
    KEY idx_outbox (tenant_id, owner_id, id),
    KEY idx_inbox (tenant_id, recipient_id, delivered_time, id),
    KEY idx_bot (tenant_id, bot_id),
    KEY idx_reviewer (tenant_id, reviewer_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 汇报业务事件与站内收件凭据';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('BOT 汇报事件', 'ai_bot_report_event', 1, 1),
('BOT 投递状态', 'ai_bot_report_state', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_bot_report_event' kind, '手动提审' title, 'MANUAL' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_bot_report_event', '周期汇报', 'SCHEDULE', 2, 'primary'
    UNION ALL SELECT 'ai_bot_report_event', '积压升级', 'ESCALATED', 3, 'warning'
    UNION ALL SELECT 'ai_bot_report_state', '准备提审', 'NEW', 1, 'info'
    UNION ALL SELECT 'ai_bot_report_state', '待审批', 'WAITING', 2, 'warning'
    UNION ALL SELECT 'ai_bot_report_state', '待投递', 'READY', 3, 'primary'
    UNION ALL SELECT 'ai_bot_report_state', '已投递', 'DONE', 4, 'success'
    UNION ALL SELECT 'ai_bot_report_state', '已驳回', 'REJECTED', 5, 'info'
    UNION ALL SELECT 'ai_bot_report_state', '未能提审', 'BLOCKED', 6, 'danger'
    UNION ALL SELECT 'ai_bot_report_state', '投递失败', 'FAILED', 7, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 不给租户套餐、普通角色或历史账号自动授权。编号冲突时不关联其他权限。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.id, d.title, p.id, d.seq, 2, d.code, 1, 1, 0, 0 FROM sys_menu p CROSS JOIN (
    SELECT 371 id, '提交汇报' title, 4 seq, 'ai:bot:report' code
    UNION ALL SELECT 372, '审批汇报', 5, 'ai:bot:approve'
    UNION ALL SELECT 373, '接收汇报', 6, 'ai:bot:receive'
) d WHERE p.id = 367 AND p.permission = 'ai:bot:query' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.code AND m.deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 367
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0 AND m.menu_type = 2 AND m.deleted = 0
  AND ((m.id = 371 AND m.permission = 'ai:bot:report') OR (m.id = 372 AND m.permission = 'ai:bot:approve')
    OR (m.id = 373 AND m.permission = 'ai:bot:receive'));
