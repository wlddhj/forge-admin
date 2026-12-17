-- 评测中心独立测试库结构。仅作用于测试数据源，无业务数据。
-- 5B-1 AI 评测中心。无参数，在已完成 5A-3 的当前业务库执行，需具备建表、字典与菜单数据写入权限。
-- 新增三张租户表、五类字典及运行监控下的评测中心。可重复执行，不修改模型、技能和线上 Agent 绑定。
CREATE TABLE IF NOT EXISTS ai_evaluation_set (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    series_key VARCHAR(36) NOT NULL,
    revision INT NOT NULL,
    name VARCHAR(80) NOT NULL,
    scenario VARCHAR(24) NOT NULL,
    sample_count INT NOT NULL,
    content MEDIUMTEXT NOT NULL,
    fingerprint CHAR(64) NOT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_set_revision (tenant_id,series_key,revision)
);

CREATE TABLE IF NOT EXISTS ai_evaluation_batch (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    set_id BIGINT NOT NULL,
    task_id BIGINT DEFAULT NULL,
    origin_id BIGINT DEFAULT NULL,
    agent_id BIGINT NOT NULL,
    factor VARCHAR(16) NOT NULL,
    plan_json MEDIUMTEXT NOT NULL,
    pilot_state VARCHAR(16) NOT NULL,
    active_agent_id BIGINT DEFAULT NULL,
    publish_by BIGINT DEFAULT NULL,
    publish_time DATETIME DEFAULT NULL,
    publish_note VARCHAR(300) DEFAULT NULL,
    rollback_by BIGINT DEFAULT NULL,
    rollback_time DATETIME DEFAULT NULL,
    rollback_note VARCHAR(300) DEFAULT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_agent_pilot (tenant_id,active_agent_id),
    UNIQUE KEY uk_eval_task (tenant_id,task_id)
);

CREATE TABLE IF NOT EXISTS ai_evaluation_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    batch_id BIGINT NOT NULL,
    sample_no INT NOT NULL,
    side VARCHAR(12) NOT NULL,
    outcome VARCHAR(24) NOT NULL,
    output_text TEXT NOT NULL,
    reason VARCHAR(512) NOT NULL,
    duration_ms INT NOT NULL,
    input_tokens INT DEFAULT NULL,
    output_tokens INT DEFAULT NULL,
    estimated_cost DECIMAL(20,9) DEFAULT NULL,
    verdict VARCHAR(12) DEFAULT NULL,
    comment_text VARCHAR(300) DEFAULT NULL,
    reviewer_id BIGINT DEFAULT NULL,
    review_time DATETIME DEFAULT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_side (tenant_id,batch_id,sample_no,side)
);
