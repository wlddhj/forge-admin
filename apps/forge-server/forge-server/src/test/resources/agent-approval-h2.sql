-- 合同 Agent 集成测试使用的内存表，列名和默认值与初始化 SQL 对齐。

CREATE ALIAS JSON_CONTAINS FOR "com.forge.integration.BusinessAgentIntegrationTest.containsId";

CREATE TABLE ai_agent_config (
    id bigint NOT NULL AUTO_INCREMENT,
    agent_code varchar(50) NOT NULL,
    agent_name varchar(100) NOT NULL,
    graph_key varchar(50) NOT NULL,
    creation_template varchar(50) DEFAULT NULL,
    description varchar(500) DEFAULT NULL,
    system_prompt text,
    user_prompt_template text,
    model_bindings VARCHAR DEFAULT NULL,
    skill_bindings VARCHAR DEFAULT NULL,
    execution_mode varchar(16) NOT NULL DEFAULT 'LEGACY',
    allowed_sources VARCHAR DEFAULT NULL,
    allowed_tools VARCHAR DEFAULT NULL,
    tools_per_step int DEFAULT NULL,
    timeout_seconds int DEFAULT NULL,
    max_steps int NOT NULL DEFAULT 8,
    status tinyint NOT NULL DEFAULT 1,
    remark varchar(255) DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by varchar(50) DEFAULT NULL,
    create_time datetime DEFAULT CURRENT_TIMESTAMP,
    update_time datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (agent_code)
);

CREATE TABLE ai_skill (
    id bigint NOT NULL AUTO_INCREMENT,
    skill_code varchar(48) NOT NULL,
    skill_name varchar(80) NOT NULL,
    description varchar(240) NOT NULL,
    instructions varchar NOT NULL,
    content_hash char(64) NOT NULL,
    revision int NOT NULL,
    state varchar(16) NOT NULL,
    author_id bigint NOT NULL,
    submitter_id bigint DEFAULT NULL,
    reviewer_id bigint DEFAULT NULL,
    latest_version int NOT NULL,
    trial_report varchar DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (skill_code, deleted)
);

CREATE TABLE ai_skill_version (
    id bigint NOT NULL AUTO_INCREMENT,
    skill_code varchar(48) NOT NULL,
    skill_name varchar(80) NOT NULL,
    description varchar(240) NOT NULL,
    instructions varchar NOT NULL,
    content_hash char(64) NOT NULL,
    skill_ref varchar(64) NOT NULL,
    version_no int NOT NULL,
    state varchar(16) NOT NULL,
    author_id bigint NOT NULL,
    reviewer_id bigint NOT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (skill_ref, deleted),
    UNIQUE (skill_code, version_no, deleted)
);

CREATE TABLE ai_skill_audit (
    id bigint NOT NULL AUTO_INCREMENT,
    skill_code varchar(48) NOT NULL,
    revision int NOT NULL,
    action_code varchar(20) NOT NULL,
    skill_ref varchar(64) DEFAULT NULL,
    content_hash char(64) NOT NULL,
    comment_text varchar(500) DEFAULT NULL,
    trial_report varchar DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE ai_tenant_skill (
    tenant_id bigint NOT NULL,
    id bigint NOT NULL AUTO_INCREMENT,
    skill_code varchar(48) NOT NULL,
    skill_name varchar(80) NOT NULL,
    description varchar(240) NOT NULL,
    instructions varchar NOT NULL,
    content_hash char(64) NOT NULL,
    revision int NOT NULL,
    state varchar(16) NOT NULL,
    author_id bigint NOT NULL,
    submitter_id bigint DEFAULT NULL,
    reviewer_id bigint DEFAULT NULL,
    latest_version int NOT NULL,
    trial_report varchar DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (tenant_id, skill_code, deleted)
);

CREATE TABLE ai_tenant_skill_version (
    tenant_id bigint NOT NULL,
    id bigint NOT NULL AUTO_INCREMENT,
    skill_code varchar(48) NOT NULL,
    skill_name varchar(80) NOT NULL,
    description varchar(240) NOT NULL,
    instructions varchar NOT NULL,
    content_hash char(64) NOT NULL,
    skill_ref varchar(64) NOT NULL,
    version_no int NOT NULL,
    state varchar(16) NOT NULL,
    author_id bigint NOT NULL,
    reviewer_id bigint NOT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (tenant_id, skill_ref, deleted),
    UNIQUE (tenant_id, skill_code, version_no, deleted)
);

CREATE TABLE ai_tenant_skill_audit (
    tenant_id bigint NOT NULL,
    id bigint NOT NULL AUTO_INCREMENT,
    skill_code varchar(48) NOT NULL,
    revision int NOT NULL,
    action_code varchar(20) NOT NULL,
    skill_ref varchar(64) DEFAULT NULL,
    content_hash char(64) NOT NULL,
    comment_text varchar(500) DEFAULT NULL,
    trial_report varchar DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS ai_skill_grant (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    skill_ref varchar(64) NOT NULL,
    granted tinyint NOT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS ai_tenant_skill_binding (
    id bigint NOT NULL AUTO_INCREMENT,
    tenant_id bigint NOT NULL,
    team_id bigint NOT NULL DEFAULT 0,
    agent_id bigint NOT NULL DEFAULT 0,
    bindings varchar DEFAULT NULL,
    create_by bigint DEFAULT NULL,
    update_by bigint DEFAULT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (tenant_id, team_id, agent_id)
);

CREATE TABLE ai_agent_access (
    id bigint AUTO_INCREMENT PRIMARY KEY, tenant_id bigint NOT NULL, agent_id bigint NOT NULL,
    user_id bigint NOT NULL, grants_json varchar NOT NULL, approval_json varchar, revision int NOT NULL,
    create_by bigint, update_by bigint, create_time datetime, update_time datetime, deleted tinyint DEFAULT 0,
    UNIQUE (tenant_id, agent_id, user_id)
);
CREATE TABLE ai_document (
    id bigint AUTO_INCREMENT PRIMARY KEY, tenant_id bigint NOT NULL, user_id bigint NOT NULL,
    attachment_id bigint, file_name varchar, content clob, summary varchar, model_name varchar,
    status int, error_message varchar, create_time datetime, update_time datetime, deleted tinyint DEFAULT 0
);

CREATE TABLE ai_agent_team (
    id bigint PRIMARY KEY, tenant_id bigint NOT NULL, team_code varchar, team_name varchar, description varchar,
    supervisor_prompt varchar, task_plan varchar, model_bindings varchar, max_rounds int, status int, remark varchar, deleted int DEFAULT 0,
    create_time datetime, update_time datetime, create_by bigint, update_by bigint
);
CREATE TABLE ai_agent_team_member (
    id bigint AUTO_INCREMENT PRIMARY KEY, tenant_id bigint NOT NULL, team_id bigint, agent_id bigint, member_role varchar,
    allowed_tools varchar, max_steps int, sort_order int, deleted int DEFAULT 0,
    create_time datetime, update_time datetime, create_by bigint, update_by bigint
);

CREATE TABLE ai_agent_run (
    pilot_batch_id BIGINT DEFAULT NULL,
    id bigint NOT NULL AUTO_INCREMENT,
    parent_task_id bigint DEFAULT NULL,
    retry_of_run_id bigint DEFAULT NULL UNIQUE,
    agent_id bigint DEFAULT NULL,
    team_id bigint DEFAULT NULL,
    conversation_id bigint DEFAULT NULL,
    user_id bigint NOT NULL,
    trigger_type varchar(20) NOT NULL DEFAULT 'CONVERSATION',
    status varchar(20) NOT NULL DEFAULT 'RUNNING',
    last_node varchar(100) DEFAULT NULL,
    error_msg varchar(500) DEFAULT NULL,
    failure_code varchar(32) DEFAULT NULL,
    execution_profile text,
    input_summary varchar(500) DEFAULT NULL,
    final_answer text,
    start_time datetime DEFAULT CURRENT_TIMESTAMP,
    end_time datetime DEFAULT NULL,
    tenant_id bigint NOT NULL DEFAULT 1,
    create_by bigint DEFAULT NULL,
    update_by varchar(50) DEFAULT NULL,
    create_time datetime DEFAULT CURRENT_TIMESTAMP,
    update_time datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE ai_agent_run_step (
    id bigint NOT NULL AUTO_INCREMENT,
    run_id bigint NOT NULL,
    seq int NOT NULL,
    node_name varchar(100) NOT NULL,
    step_type varchar(20) NOT NULL,
    model_id bigint DEFAULT NULL,
    tool_name varchar(50) DEFAULT NULL,
    step_input VARCHAR,
    step_output VARCHAR,
    tokens_in int DEFAULT 0,
    tokens_out int DEFAULT 0,
    duration_ms int DEFAULT 0,
    status varchar(20) NOT NULL DEFAULT 'SUCCESS',
    error varchar(500) DEFAULT NULL,
    tenant_id bigint NOT NULL DEFAULT 1,
    create_by bigint DEFAULT NULL,
    update_by varchar(50) DEFAULT NULL,
    create_time datetime DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE ai_agent_todo (
    id bigint NOT NULL AUTO_INCREMENT,
    run_id bigint NOT NULL,
    title varchar(200) NOT NULL,
    content VARCHAR,
    status varchar(20) NOT NULL DEFAULT 'PENDING',
    approver_ids VARCHAR DEFAULT NULL,
    approval_scope char(64) DEFAULT NULL,
    handler_id bigint DEFAULT NULL,
    handler_name varchar(50) DEFAULT NULL,
    handle_comment varchar(500) DEFAULT NULL,
    handle_time datetime DEFAULT NULL,
    tenant_id bigint NOT NULL DEFAULT 1,
    create_by bigint DEFAULT NULL,
    update_by varchar(50) DEFAULT NULL,
    create_time datetime DEFAULT CURRENT_TIMESTAMP,
    update_time datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted tinyint DEFAULT 0,
    PRIMARY KEY (id)
);

-- 图检查点与工具凭据共用存储。测试需真实执行唯一键及队列事务。
CREATE TABLE ai_agent_checkpoint (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    run_id BIGINT NOT NULL,
    thread_id VARCHAR(64) NOT NULL,
    checkpoint_id VARCHAR(64) NOT NULL,
    parent_id VARCHAR(64),
    node VARCHAR(100),
    next_node_id VARCHAR(100),
    state VARCHAR,
    tenant_id BIGINT NOT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(thread_id, checkpoint_id)
);

CREATE TABLE ai_agent_approval_resume (
    todo_id BIGINT NOT NULL PRIMARY KEY,
    run_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    approved BOOLEAN NOT NULL,
    legacy_unverified BOOLEAN DEFAULT FALSE NOT NULL,
    status VARCHAR(16) DEFAULT 'QUEUED' NOT NULL,
    attempts INT DEFAULT 0 NOT NULL,
    lease_token VARCHAR(36),
    lease_expire_time DATETIME,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP
);

-- 所有新测试任务初始即到期，避免 H2 秒级时间取整使同步恢复断言依赖当前毫秒。
CREATE TABLE ai_agent_operation (
    run_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    agent_code VARCHAR(50) NOT NULL,
    command_version INT NOT NULL,
    resource_type VARCHAR(80) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    source VARCHAR(80) NOT NULL,
    requester_id BIGINT NOT NULL,
    approver_id BIGINT DEFAULT NULL,
    command_json VARCHAR NOT NULL,
    status VARCHAR(16) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt DATETIME NOT NULL DEFAULT '2000-01-01 00:00:00',
    PRIMARY KEY (run_id),
    CONSTRAINT fk_ai_operation_run FOREIGN KEY (run_id) REFERENCES ai_agent_run(id) ON DELETE CASCADE
);

CREATE TABLE ct_contract (
    id BIGINT NOT NULL AUTO_INCREMENT,
    contract_no VARCHAR(64) DEFAULT NULL,
    title VARCHAR(200) NOT NULL,
    template_id BIGINT NOT NULL,
    template_version_id BIGINT NOT NULL,
    field_values_json VARCHAR ,
    status TINYINT NOT NULL DEFAULT 0,
    rendered_html VARCHAR ,
    pdf_attachment_id BIGINT DEFAULT NULL,
    process_instance_id BIGINT DEFAULT NULL,
    process_no VARCHAR(64) DEFAULT NULL,
    remark VARCHAR(500) DEFAULT NULL,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted BIGINT NOT NULL DEFAULT 0,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id)
);

-- 合同模板生成与首版保存使用现有表结构，H2 中保留字段长度和唯一约束。

CREATE TABLE ct_category (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    category_name VARCHAR(100) NOT NULL,
    category_code VARCHAR(100) NOT NULL,
    parent_id     BIGINT       NOT NULL DEFAULT 0,
    sort_order    INT          NOT NULL DEFAULT 0,
    status        TINYINT      NOT NULL DEFAULT 1,
    remark        VARCHAR(255) DEFAULT NULL,
    create_by     BIGINT       DEFAULT NULL,
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by     BIGINT       DEFAULT NULL,
    update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted       BIGINT       NOT NULL DEFAULT 0,
    tenant_id     BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_code (tenant_id, category_code, deleted)
);

CREATE TABLE ct_template (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    category_id        BIGINT       NOT NULL,
    name               VARCHAR(100) NOT NULL,
    current_version_id BIGINT       DEFAULT NULL,
    status             TINYINT      NOT NULL DEFAULT 0,
    paper_size         VARCHAR(16)  NOT NULL DEFAULT 'A4',
    paper_orientation  VARCHAR(9)   NOT NULL DEFAULT 'PORTRAIT',
    margin_preset      VARCHAR(8)   NOT NULL DEFAULT 'NORMAL',
    custom_width_mm    DECIMAL(6,1) DEFAULT NULL,
    custom_height_mm   DECIMAL(6,1) DEFAULT NULL,
    remark             VARCHAR(500) DEFAULT NULL,
    create_by          BIGINT       DEFAULT NULL,
    create_time        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by          BIGINT       DEFAULT NULL,
    update_time        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted            BIGINT       NOT NULL DEFAULT 0,
    tenant_id          BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_name (tenant_id, name, deleted)
);

CREATE TABLE ct_template_version (
    id              BIGINT      NOT NULL AUTO_INCREMENT,
    template_id     BIGINT      NOT NULL,
    version_no      INT         NOT NULL DEFAULT 1,
    content_html    MEDIUMTEXT,
    field_defs_json MEDIUMTEXT,
    change_log      VARCHAR(500) DEFAULT NULL,
    create_by       BIGINT      DEFAULT NULL,
    create_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       BIGINT      DEFAULT NULL,
    update_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         BIGINT      NOT NULL DEFAULT 0,
    tenant_id       BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_template_ver (template_id, version_no, deleted)
);

-- 模板保存会按租户更新已有图片附件的业务绑定。
CREATE TABLE sys_attachment (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    biz_type VARCHAR(50),
    biz_id BIGINT,
    file_url VARCHAR(500)
);

-- 共用任务的 H2 表与生产保持相同的状态、租约和活跃分组唯一键。
CREATE TABLE IF NOT EXISTS `ai_agent_task` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT,
    `tenant_id`         BIGINT       NOT NULL DEFAULT 1,
    `user_id`           BIGINT       NOT NULL,
    `task_type`         VARCHAR(80)  NOT NULL,
    `scope_key`         VARCHAR(80)  NOT NULL,
    `subject_key`       VARCHAR(80)  NOT NULL,
    `title`             VARCHAR(100) NOT NULL,
    `status`            VARCHAR(16)  NOT NULL DEFAULT 'QUEUED',
    `completed_count`   INT          NOT NULL DEFAULT 0,
    `total_count`       INT          NOT NULL,
    `message`           VARCHAR(255) DEFAULT NULL,
    `run_id`            BIGINT       DEFAULT NULL,
    `active_key`        VARCHAR(80)  DEFAULT NULL,
    `lease_token`       VARCHAR(36)  DEFAULT NULL,
    `lease_expire_time` DATETIME     DEFAULT NULL,
    `deadline_time`     DATETIME     DEFAULT NULL,
    `step_deadline_time` DATETIME    DEFAULT NULL,
    `input_json`        MEDIUMTEXT   NOT NULL,
    `step_in_flight`    TINYINT      DEFAULT 0,
    `checkpoint_json`   MEDIUMTEXT,
    `result_json`       MEDIUMTEXT,
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_agent_task_active` (`tenant_id`, `user_id`, `task_type`, `scope_key`, `active_key`)
);

-- 任务中心的 H2 兼容结构。测试显式写入历史，触发器的事务语义另由 MySQL 脚本验证。
ALTER TABLE ai_agent_task ADD COLUMN heartbeat_time DATETIME;
ALTER TABLE ai_agent_run ADD COLUMN heartbeat_time DATETIME;
ALTER TABLE ai_agent_run ADD COLUMN current_step VARCHAR(80);
CREATE TABLE ai_task_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL,
    source_type VARCHAR(12) NOT NULL, source_id BIGINT NOT NULL, run_id BIGINT,
    event_kind VARCHAR(24) NOT NULL, state VARCHAR(24), completed_count INT, total_count INT,
    stage VARCHAR(255), event_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);
