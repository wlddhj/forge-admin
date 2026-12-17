-- 4A 长期记忆。无参数，在已安装 AI 模块的业务库执行。新增记忆、个人开关、采纳历史和授权字典。
-- 旧账号默认关闭，不扫描或导入会话。重复执行保留已有偏好和权限，不给租户套餐或普通角色自动授权。
CREATE TABLE IF NOT EXISTS ai_memory (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '记忆编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '个人所有者或租户事实的首位发布者',
    scope_type varchar(16) NOT NULL COMMENT 'PERSONAL 个人偏好，TENANT 租户事实，创建后不可更改',
    keyword varchar(40) NOT NULL DEFAULT '' COMMENT '触发词，个人偏好可为空表示通用',
    content varchar(200) NOT NULL COMMENT '用户确认的纯文本，删除时擦除',
    source_run_id bigint DEFAULT NULL COMMENT '本人成功的对话运行，手动录入及租户事实为空',
    expire_time datetime NOT NULL COMMENT '失效时间，到时停止召回',
    revision int NOT NULL DEFAULT 1 COMMENT '确认版本，每次纠错或删除递增',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_memory_personal (tenant_id, scope_type, user_id, deleted, update_time, id),
    KEY idx_memory_tenant (tenant_id, scope_type, deleted, update_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='已确认的长期记忆';

CREATE TABLE IF NOT EXISTS ai_memory_setting (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '设置编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '设置所属用户',
    is_enabled tinyint NOT NULL DEFAULT 0 COMMENT '1 允许在本租户的对话中使用，0 退出',
    revision int NOT NULL COMMENT '同意版本，重新开启不会复用退出前的运行授权',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_memory_user (tenant_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户按租户独立确认的长期记忆开关';

-- 采纳记录不保存内容、触发词、用户问题或模型输出。撤回后仍据此排除受记忆影响的短期历史。
CREATE TABLE IF NOT EXISTS ai_memory_audit (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '事件编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '确认、纠错、删除、开关或召回的本人',
    action_type varchar(16) NOT NULL COMMENT 'CONFIRM CORRECT REMOVE ENABLE DISABLE RECALL',
    memory_id bigint DEFAULT NULL COMMENT '记忆编号，开关变更为空',
    scope_type varchar(16) DEFAULT NULL COMMENT '条目作用域，开关变更为空',
    revision int DEFAULT NULL COMMENT '当次记忆版本',
    setting_revision int DEFAULT NULL COMMENT '当次开关版本',
    run_id bigint DEFAULT NULL COMMENT '确认来源或采用该记忆的 Agent 运行',
    reply_id bigint DEFAULT NULL COMMENT '采用该记忆的普通对话回复主键',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_memory_history (tenant_id, user_id, id),
    KEY idx_memory_run (tenant_id, run_id, action_type),
    KEY idx_memory_reply (tenant_id, reply_id, action_type),
    KEY idx_memory_item (tenant_id, memory_id, revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='长期记忆采纳和使用记录';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('记忆范围', 'ai_memory_scope', 1, 1),
('记忆操作', 'ai_memory_action', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_memory_scope' kind, '个人偏好' title, 'PERSONAL' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_memory_scope', '租户事实', 'TENANT', 2, 'warning'
    UNION ALL SELECT 'ai_memory_action', '确认保存', 'CONFIRM', 1, 'success'
    UNION ALL SELECT 'ai_memory_action', '修正', 'CORRECT', 2, 'primary'
    UNION ALL SELECT 'ai_memory_action', '删除', 'REMOVE', 3, 'danger'
    UNION ALL SELECT 'ai_memory_action', '开启召回', 'ENABLE', 4, 'success'
    UNION ALL SELECT 'ai_memory_action', '关闭召回', 'DISABLE', 5, 'info'
    UNION ALL SELECT 'ai_memory_action', '对话采用', 'RECALL', 6, 'primary'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 入口位于智能对话内。仅为实际匹配的菜单授权，避免自定义编号冲突扩大可见范围。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.id, d.title, p.id, d.seq, 2, d.code, 1, 1, 0, 0 FROM sys_menu p CROSS JOIN (
    SELECT 374 id, '使用长期记忆' title, 6 seq, 'ai:memory:use' code
    UNION ALL SELECT 375, '发布租户事实', 7, 'ai:memory:publish'
) d WHERE p.id = 301 AND p.permission = 'ai:chat:list' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.code AND m.deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 301
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0 AND m.menu_type = 2 AND m.deleted = 0
  AND ((m.id = 374 AND m.permission = 'ai:memory:use') OR (m.id = 375 AND m.permission = 'ai:memory:publish'));
