-- 仅供 BOT 集成测试的内存库，配合 agent-approval-h2.sql 使用。保留真实窗口唯一约束和工作流租户列。
CREATE TABLE flw_process (id bigint PRIMARY KEY, tenant_id bigint, process_key varchar, process_name varchar);
CREATE TABLE flw_instance (id bigint PRIMARY KEY, tenant_id bigint, process_id bigint, create_time datetime);
CREATE TABLE IF NOT EXISTS ai_bot (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    owner_id bigint NOT NULL,
    template_code varchar(50) NOT NULL,
    bot_name varchar(80) NOT NULL,
    state varchar(16) NOT NULL DEFAULT 'PAUSED',
    first_time char(5) NOT NULL,
    interval_hours int NOT NULL,
    quiet_start char(5) DEFAULT NULL,
    quiet_end char(5) DEFAULT NULL,
    daily_limit int NOT NULL,
    next_fire_time datetime DEFAULT NULL,
    revision int NOT NULL DEFAULT 1,
    create_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by bigint DEFAULT NULL,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS ai_bot_execution (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    bot_id bigint NOT NULL,
    owner_id bigint NOT NULL,
    window_time datetime NOT NULL,
    attempt_no int NOT NULL,
    trigger_type varchar(16) NOT NULL,
    revision int NOT NULL,
    state varchar(16) NOT NULL,
    budget_day date NOT NULL,
    budget_state varchar(16) NOT NULL,
    daily_limit int NOT NULL,
    run_id bigint DEFAULT NULL,
    deadline_time datetime NOT NULL,
    finish_time datetime DEFAULT NULL,
    message varchar(200) DEFAULT NULL,
    draft text,
    create_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by bigint DEFAULT NULL,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_window (tenant_id, bot_id, window_time, attempt_no)
);
