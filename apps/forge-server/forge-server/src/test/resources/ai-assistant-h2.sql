-- 6A 隔离集成测试，无参数，仅在 H2 创建助手设置和单轮引用表。
CREATE TABLE IF NOT EXISTS ai_assistant_setting (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    user_id bigint NOT NULL,
    target_key varchar(40) DEFAULT NULL,
    revision int NOT NULL DEFAULT 1,
    method_epoch int NOT NULL DEFAULT 0,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assistant_owner (tenant_id, user_id)
);

CREATE TABLE IF NOT EXISTS ai_assistant_method_use (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    user_id bigint NOT NULL,
    method_id bigint NOT NULL,
    method_epoch int NOT NULL,
    run_id bigint DEFAULT NULL,
    reply_id bigint DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assistant_run (tenant_id, run_id),
    UNIQUE KEY uk_assistant_reply (tenant_id, reply_id),
    CONSTRAINT chk_assistant_turn CHECK ((run_id IS NULL) <> (reply_id IS NULL))
);
