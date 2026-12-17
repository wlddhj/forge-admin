-- 4A 测试建表。无参数，仅由集成测试写入独立 H2 内存库。
CREATE TABLE IF NOT EXISTS ai_memory (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    user_id bigint NOT NULL,
    scope_type varchar(16) NOT NULL,
    keyword varchar(40) NOT NULL DEFAULT '',
    content varchar(200) NOT NULL,
    source_run_id bigint DEFAULT NULL,
    expire_time datetime NOT NULL,
    revision int NOT NULL DEFAULT 1,
    create_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by bigint DEFAULT NULL,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS ai_memory_setting (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    user_id bigint NOT NULL,
    is_enabled tinyint NOT NULL DEFAULT 0,
    revision int NOT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_memory_user (tenant_id, user_id)
);

-- 采纳记录不保存内容、触发词、用户问题或模型输出。撤回后仍据此排除受记忆影响的短期历史。
CREATE TABLE IF NOT EXISTS ai_memory_audit (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    user_id bigint NOT NULL,
    action_type varchar(16) NOT NULL,
    memory_id bigint DEFAULT NULL,
    scope_type varchar(16) DEFAULT NULL,
    revision int DEFAULT NULL,
    setting_revision int DEFAULT NULL,
    run_id bigint DEFAULT NULL,
    reply_id bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
