-- 3B BOT 汇报。无参数，仅由集成测试在 H2 内存库建表。
-- 增加汇报规则和事件表。不会为旧岗位启用汇报或投递历史草稿。
CREATE TABLE IF NOT EXISTS ai_bot_report_rule (
    bot_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    enabled tinyint NOT NULL DEFAULT 0,
    reviewer_id bigint DEFAULT NULL,
    recipient_id bigint DEFAULT NULL,
    threshold int DEFAULT NULL,
    escalation_id bigint DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by bigint DEFAULT NULL,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (bot_id)
);

-- 巡检尝试编号是稳定事件标识。审批命令和待办复用 ai_agent_operation、ai_agent_todo。
-- delivered_time 与命令完成在同一事务提交，接收箱仅显示已投递记录。正文只保存在原巡检记录。
CREATE TABLE IF NOT EXISTS ai_bot_report (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    bot_id bigint NOT NULL,
    execution_id bigint NOT NULL,
    revision int NOT NULL,
    event_type varchar(16) NOT NULL,
    owner_id bigint NOT NULL,
    reviewer_id bigint NOT NULL,
    recipient_id bigint NOT NULL,
    draft_hash char(64) NOT NULL,
    blocked tinyint NOT NULL DEFAULT 0,
    approval_run_id bigint DEFAULT NULL,
    delivered_time datetime DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by bigint DEFAULT NULL,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_recipient (tenant_id, execution_id, recipient_id),
    UNIQUE KEY uk_approval (tenant_id, approval_run_id)
);
