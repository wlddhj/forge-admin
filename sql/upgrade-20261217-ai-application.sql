-- 5A-1 应用中心。无参数，在已安装 AI 模块的当前库手工执行，可重复运行。
-- 创建个人应用偏好表、应用分类字典和入口。只为内置平台角色登记新菜单，不调整业务操作和套餐授权。
CREATE TABLE IF NOT EXISTS ai_application_preference (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '偏好编号',
    tenant_id bigint NOT NULL COMMENT '操作租户编号',
    user_id bigint NOT NULL COMMENT '登录用户编号',
    app_key varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '入口类型和稳定标识',
    favorite_time datetime(6) DEFAULT NULL COMMENT '收藏时间，空表示未收藏',
    visit_time datetime(6) DEFAULT NULL COMMENT '最近成功进入时间，空表示尚未进入',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，取消收藏只清空收藏时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_user_app (tenant_id, user_id, app_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='应用中心个人收藏及最近使用';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('AI 应用分类', 'ai_application_category', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_application_category', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '智能体' title, 'AGENT' val, 1 seq, 'primary' style
    UNION ALL SELECT '智能员工', 'BOT', 2, 'success'
    UNION ALL SELECT '业务应用', 'BUSINESS', 3, 'warning'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = 'ai_application_category' AND e.dict_value = d.val AND e.deleted = 0
);

-- 保留原分组和默认对话入口。预留编号被其他菜单占用时自动分配，不复用冲突的路由或权限。
INSERT INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT IF(EXISTS(SELECT 1 FROM sys_menu WHERE id = 385), NULL, 385), '应用中心', p.id, '/ai/application',
       '/views/ai/application/index', 'Grid', 0, 1, 'ai:application:query', 1, 1, 0, 0
FROM sys_menu p WHERE p.id = 300 AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE route_path = '/ai/application' OR permission = 'ai:application:query');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 300 AND m.menu_type = 1 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND m.route_path = '/ai/application' AND m.permission = 'ai:application:query'
  AND m.component_path = '/views/ai/application/index';
