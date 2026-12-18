-- 6A 个人智能助手。无参数，在已安装 4B+ 的业务库执行。新增个人设置、单轮方法引用和独立菜单。
-- 不导入历史、不自动开启记忆、不修改模型、技能、任务或租户套餐。重复运行保留原有设置。
CREATE TABLE IF NOT EXISTS ai_assistant_setting (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '个人设置编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '本人账号',
    target_key varchar(40) DEFAULT NULL COMMENT '默认对话目标，类型与稳定主键组合，空值表示沿用系统默认',
    revision int NOT NULL DEFAULT 1 COMMENT '设置版本，首次写入为 1',
    method_epoch int NOT NULL DEFAULT 0 COMMENT '重置时递增，使之前选用的个人方法失效',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次设置时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近设置时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，重置只清除配置',
    PRIMARY KEY (id),
    UNIQUE KEY uk_assistant_owner (tenant_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本人在当前租户的对话默认目标和重置版本';

CREATE TABLE IF NOT EXISTS ai_assistant_method_use (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '本轮个人方法引用编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '选用人，必须为方法所有者及对话发起人',
    method_id bigint NOT NULL COMMENT '本轮选中的个人方法，不复制正文',
    method_epoch int NOT NULL COMMENT '选用时的重置版本',
    run_id bigint DEFAULT NULL COMMENT '交互运行编号，与普通回复二选一',
    reply_id bigint DEFAULT NULL COMMENT '普通回复主键，与运行二选一',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '选用时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '保留引用坐标，用于隔离后续对话历史',
    PRIMARY KEY (id),
    UNIQUE KEY uk_assistant_run (tenant_id, run_id),
    UNIQUE KEY uk_assistant_reply (tenant_id, reply_id),
    CONSTRAINT chk_assistant_turn CHECK ((run_id IS NULL) <> (reply_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='仅限交互对话的单轮个人方法引用';

-- 直接入口复用对话、应用、任务和记忆的原有权限，不授予额外业务能力。
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '个人助手', p.id, '/ai/assistant', '/views/ai/assistant/index', 'UserFilled', -2, 1,
       'ai:assistant:query', 1, 1, 0, 0
FROM sys_menu p WHERE p.id = 300 AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE route_path = '/ai/assistant' OR permission = 'ai:assistant:query');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 300 AND m.menu_type = 1 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND m.route_path = '/ai/assistant' AND m.permission = 'ai:assistant:query'
  AND m.component_path = '/views/ai/assistant/index';
