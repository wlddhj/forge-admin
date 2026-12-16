-- 3A BOT 试点。无参数，在已完成 2B 的当前库创建岗位与执行流水、字典和角色 1 菜单。不会创建实例、启动巡检或投递消息。
CREATE TABLE IF NOT EXISTS ai_bot (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id bigint NOT NULL COMMENT '业务租户编号',
    owner_id bigint NOT NULL COMMENT '负责人兼执行用户，取当前登录人',
    template_code varchar(50) NOT NULL COMMENT '岗位模板编码，对应受控业务 Agent',
    bot_name varchar(80) NOT NULL COMMENT '本人设置的岗位名称',
    state varchar(16) NOT NULL DEFAULT 'PAUSED' COMMENT '调度状态，PAUSED 暂停，ACTIVE 启用',
    first_time char(5) NOT NULL COMMENT '启用后的首次运行时刻，上海时间 HH:mm',
    interval_hours int NOT NULL COMMENT '首次运行后每隔 1 到 24 小时执行',
    quiet_start char(5) DEFAULT NULL COMMENT '定时静默起点 HH:mm，含起点，空表示关闭',
    quiet_end char(5) DEFAULT NULL COMMENT '定时静默终点 HH:mm，不含终点，支持跨日',
    daily_limit int NOT NULL COMMENT '每日 Agent 启动上限，手动、周期和重试共用',
    next_fire_time datetime DEFAULT NULL COMMENT '下一周期窗口，暂停时为空',
    revision int NOT NULL DEFAULT 1 COMMENT '配置和开关的并发版本，从 1 开始',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_owner (tenant_id, owner_id, id),
    KEY idx_due (state, deleted, next_fire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 租户岗位实例';

CREATE TABLE IF NOT EXISTS ai_bot_execution (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id bigint NOT NULL COMMENT '业务租户编号',
    bot_id bigint NOT NULL COMMENT '所属岗位实例',
    owner_id bigint NOT NULL COMMENT '本次执行身份，手动操作时也是触发人',
    window_time datetime NOT NULL COMMENT '按上海时间分钟去重，重试沿用原触发窗口',
    attempt_no int NOT NULL COMMENT '同一窗口从 1 开始，失败后显式重试递增',
    trigger_type varchar(16) NOT NULL COMMENT '触发方式 MANUAL、SCHEDULE 或 RETRY',
    revision int NOT NULL COMMENT '触发时的岗位配置版本',
    state varchar(16) NOT NULL COMMENT '排队、执行中、成功、失败、取消或跳过',
    budget_day date NOT NULL COMMENT '额度归属日，按上海时间计算',
    budget_state varchar(16) NOT NULL COMMENT '本次额度状态 RESERVED 预留、USED 已用、RELEASED 已释放',
    daily_limit int NOT NULL COMMENT '触发时每日额度上限',
    run_id bigint DEFAULT NULL COMMENT 'Agent 运行编号，启动前为空',
    deadline_time datetime NOT NULL COMMENT '队列或执行截止时间，过期禁止自动重放',
    finish_time datetime DEFAULT NULL COMMENT '进入终态的时间',
    message varchar(200) DEFAULT NULL COMMENT '可公开的完成或失败说明，禁止写入原始异常',
    draft text COMMENT '仅成功后生成的本人汇报草稿，禁止自动发送',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_owner (tenant_id, owner_id, id),
    UNIQUE KEY uk_window (tenant_id, bot_id, window_time, attempt_no),
    KEY idx_budget (tenant_id, bot_id, budget_day, budget_state),
    KEY idx_history (tenant_id, bot_id, id),
    KEY idx_dispatch (state, deleted, deadline_time),
    KEY idx_run (tenant_id, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 触发记录及逐次预算流水';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('BOT 调度状态', 'ai_bot_state', 1, 1),
('BOT 触发方式', 'ai_bot_trigger', 1, 1),
('BOT 执行状态', 'ai_bot_execution_state', 1, 1),
('BOT 额度状态', 'ai_bot_budget_state', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_bot_state' kind, '暂停' title, 'PAUSED' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_bot_state' kind, '已启用' title, 'ACTIVE' val, 2 seq, 'success' style
    UNION ALL SELECT 'ai_bot_trigger' kind, '手动试跑' title, 'MANUAL' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_bot_trigger' kind, '周期巡检' title, 'SCHEDULE' val, 2 seq, 'info' style
    UNION ALL SELECT 'ai_bot_trigger' kind, '失败重试' title, 'RETRY' val, 3 seq, 'warning' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '排队中' title, 'QUEUED' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '执行中' title, 'RUNNING' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '已生成' title, 'SUCCEEDED' val, 3 seq, 'success' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '失败' title, 'FAILED' val, 4 seq, 'danger' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '已取消' title, 'CANCELLED' val, 5 seq, 'info' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '已跳过' title, 'SKIPPED' val, 6 seq, 'warning' style
    UNION ALL SELECT 'ai_bot_budget_state' kind, '已预留' title, 'RESERVED' val, 1 seq, 'warning' style
    UNION ALL SELECT 'ai_bot_budget_state' kind, '已使用' title, 'USED' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_bot_budget_state' kind, '未占用' title, 'RELEASED' val, 3 seq, 'info' style
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(367, 'BOT 巡检', 300, '/ai/bot', '/views/ai/bot/index', 'AlarmClock', 11, 1, 'ai:bot:query', 1, 1, 0, 0),
(368, '维护岗位', 367, '', '', '', 1, 2, 'ai:bot:edit', 1, 1, 0, 0),
(369, '试跑与重试', 367, '', '', '', 2, 2, 'ai:bot:run', 1, 1, 0, 0),
(370, '启停巡检', 367, '', '', '', 3, 2, 'ai:bot:toggle', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE deleted = 0 AND id BETWEEN 367 AND 370 AND permission LIKE 'ai:bot:%';
