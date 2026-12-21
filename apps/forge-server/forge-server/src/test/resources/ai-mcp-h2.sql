-- 6B 与 6B+ 集成测试。无参数，仅在独立 H2 库创建租户设置、服务和审计表。
CREATE TABLE IF NOT EXISTS ai_mcp_setting (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    service_code varchar(32) DEFAULT NULL,
    binding_hash char(64) DEFAULT NULL,
    revision int NOT NULL DEFAULT 1,
    window_start datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    call_count int NOT NULL DEFAULT 0,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_setting_tenant (tenant_id)
);

CREATE TABLE IF NOT EXISTS ai_mcp_call (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    user_id bigint NOT NULL,
    run_id bigint DEFAULT NULL,
    bot_identity_id bigint DEFAULT NULL,
    bot_revision int DEFAULT NULL,
    bot_execution_id bigint DEFAULT NULL,
    budget_date date DEFAULT NULL,
    trace_json text,
    request_key char(36) NOT NULL,
    tool_code varchar(64) NOT NULL,
    remote_tool varchar(128) DEFAULT NULL,
    service_code varchar(32) DEFAULT NULL,
    result_code varchar(24) NOT NULL,
    elapsed_ms int DEFAULT NULL,
    timeout_detail varchar(128) DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_request (tenant_id, request_key),
    UNIQUE KEY uk_mcp_bot_attempt (tenant_id, bot_execution_id, remote_tool),
    KEY idx_mcp_bot_budget (tenant_id, bot_identity_id, budget_date, deleted),
    KEY idx_mcp_run (tenant_id, deleted, run_id, id),
    KEY idx_mcp_recent (tenant_id, deleted, id)
);

-- 6B+ 租户服务、凭据及工具授权。
CREATE TABLE IF NOT EXISTS ai_mcp_service (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    service_code varchar(32) NOT NULL,
    display_name varchar(64) NOT NULL,
    endpoint varchar(512) NOT NULL,
    callback_id bigint DEFAULT NULL,
    credential_cipher text DEFAULT NULL,
    catalog_json text DEFAULT NULL,
    grants_json varchar(512) NOT NULL DEFAULT '[]',
    checked_at datetime DEFAULT NULL,
    timeout_seconds int DEFAULT NULL,
    public_repository_id bigint DEFAULT NULL,
    is_verification_authenticated tinyint NOT NULL DEFAULT 0,
    revision int NOT NULL DEFAULT 1,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_service_code (tenant_id, service_code, deleted),
    KEY idx_mcp_service_list (tenant_id, deleted, id)
);

-- 7B-1 临时租户身份及日预算测试。
CREATE TABLE IF NOT EXISTS ai_bot_identity (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    identity_name varchar(80) NOT NULL,
    enabled tinyint NOT NULL DEFAULT 0,
    daily_limit int NOT NULL,
    bindings_json text NOT NULL,
    revision int NOT NULL DEFAULT 1,
    create_by bigint NOT NULL,
    update_by bigint NOT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_bot_identity_name (tenant_id, identity_name),
    KEY idx_bot_identity_list (tenant_id, deleted, id)
);
