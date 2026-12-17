-- 仅供隔离集成测试使用，类型及唯一约束与成本升级脚本一致。
CREATE TABLE IF NOT EXISTS ai_cost_budget (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    model_id BIGINT NOT NULL,
    amount DECIMAL(20,9) DEFAULT NULL,
    warning_percent INT NOT NULL,
    is_hard TINYINT NOT NULL,
    revision INT NOT NULL,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_budget (tenant_id,model_id)
);

CREATE TABLE IF NOT EXISTS ai_cost_period (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    model_id BIGINT NOT NULL,
    month_start DATE NOT NULL,
    spent DECIMAL(24,9) NOT NULL DEFAULT 0,
    reserved DECIMAL(24,9) NOT NULL DEFAULT 0,
    uncovered INT NOT NULL DEFAULT 0,
    pending_count INT NOT NULL DEFAULT 0,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_period (tenant_id,month_start,model_id)
);

CREATE TABLE IF NOT EXISTS ai_cost_call (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    call_key CHAR(36) NOT NULL,
    month_start DATE NOT NULL,
    user_id BIGINT NOT NULL,
    source VARCHAR(24) NOT NULL,
    model_id BIGINT NOT NULL,
    model_name VARCHAR(128) NOT NULL,
    agent_id BIGINT DEFAULT NULL,
    team_id BIGINT DEFAULT NULL,
    run_id BIGINT DEFAULT NULL,
    task_id BIGINT DEFAULT NULL,
    bot_id BIGINT DEFAULT NULL,
    job_id BIGINT DEFAULT NULL,
    execution_id BIGINT DEFAULT NULL,
    attempt_no INT DEFAULT NULL,
    batch_id BIGINT DEFAULT NULL,
    skill_refs TEXT,
    price_version CHAR(64) NOT NULL,
    price_time DATETIME(6) DEFAULT NULL,
    input_price DECIMAL(10,6) DEFAULT NULL,
    output_price DECIMAL(10,6) DEFAULT NULL,
    input_tokens BIGINT DEFAULT NULL,
    output_tokens BIGINT DEFAULT NULL,
    usage_type VARCHAR(16) NOT NULL,
    state VARCHAR(16) NOT NULL,
    reserved DECIMAL(24,9) NOT NULL,
    amount DECIMAL(24,9) DEFAULT NULL,
    is_success TINYINT DEFAULT NULL,
    duration_ms BIGINT DEFAULT NULL,
    sent_time DATETIME DEFAULT NULL,
    finish_time DATETIME DEFAULT NULL,
    resolve_note VARCHAR(300) DEFAULT NULL,
    resolve_time DATETIME DEFAULT NULL,
    resolve_by BIGINT DEFAULT NULL,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_call (tenant_id,call_key),
    KEY idx_cost_model (tenant_id,month_start,model_id,id),
    KEY idx_cost_user (tenant_id,month_start,user_id,id),
    KEY idx_cost_pending (tenant_id,state,month_start,id),
    KEY idx_cost_agent (tenant_id,agent_id,month_start),
    KEY idx_cost_bot (tenant_id,bot_id,month_start),
    KEY idx_cost_run (tenant_id,run_id),
    KEY idx_cost_batch (tenant_id,batch_id),
    KEY idx_cost_task (tenant_id,task_id),
    KEY idx_cost_platform (month_start,tenant_id)
);


CREATE TABLE ai_model_config (
    id BIGINT PRIMARY KEY, model_name VARCHAR(80), context_window INT, input_price DECIMAL(10,6),
    output_price DECIMAL(10,6), price_time DATETIME(6), create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted INT DEFAULT 0
);
INSERT INTO ai_model_config (id,model_name,context_window,input_price,output_price)
VALUES (1,'计价模型',1000,1,2),(2,'待定价模型',1000,0,1),(3,'备用模型',1000,1,2);
