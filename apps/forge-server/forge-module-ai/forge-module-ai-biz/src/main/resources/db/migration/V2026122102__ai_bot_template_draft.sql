-- 7B-2.2 租户自定义岗位模板。无参数，在已部署 7B-2.1 的当前业务库执行。
-- 新建空的租户草稿表及自动化中心的三个按钮。只为首次新增的按钮授权内置平台角色。
-- 不注册 Agent、不创建岗位、不变更租户套餐、现有角色授权或调度数据。重跑不会恢复已撤销的权限。
CREATE TABLE IF NOT EXISTS ai_bot_template_draft (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '独立草稿编号，不能用于执行',
    tenant_id BIGINT NOT NULL COMMENT '所属业务租户',
    template_name VARCHAR(80) NOT NULL COMMENT '租户内草稿名称',
    description VARCHAR(300) NOT NULL DEFAULT '' COMMENT '用途说明，空字符串表示未填写',
    source_code VARCHAR(50) NOT NULL COMMENT '提供只读数据的已部署模板编码',
    rules_json TEXT NOT NULL COMMENT '受控范围、分析要求和输出栏目，无凭据或调度参数',
    revision INT NOT NULL DEFAULT 1 COMMENT '编辑修订号，从1递增，与发布版本无关',
    create_by BIGINT DEFAULT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '最后修改人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后修改时间',
    deleted BIGINT NOT NULL DEFAULT 0 COMMENT '0有效，删除时写入本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_template_name (tenant_id, template_name, deleted),
    KEY idx_draft_page (tenant_id, deleted, update_time, id),
    KEY idx_draft_source (tenant_id, source_code, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 租户岗位模板草稿';

-- 只挂在唯一的正式入口下。已有同权限码的按钮不重绑、不重新授予。
SET @draft_parent = (
    SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu root ON root.id=g.parent_id AND root.route_path='/ai' AND root.menu_type=0 AND root.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.route_path='/ai/automation-center'
      AND m.component_path='/views/ai/automation-center/index' AND m.permission='ai:automation:query'
    HAVING COUNT(*)=1
);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '查看岗位模板草稿', @draft_parent, '', '', '', 1, 2, 'ai:bot-template:query', 1, 1, 0, 0
WHERE @draft_parent IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot-template:query');
SET @draft_query = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '新建和编辑岗位模板草稿', @draft_parent, '', '', '', 2, 2, 'ai:bot-template:edit', 1, 1, 0, 0
WHERE @draft_parent IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot-template:edit');
SET @draft_edit = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '删除岗位模板草稿', @draft_parent, '', '', '', 3, 2, 'ai:bot-template:delete', 1, 1, 0, 0
WHERE @draft_parent IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot-template:delete');
SET @draft_delete = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.id IN (@draft_query, @draft_edit, @draft_delete)
WHERE r.deleted=0 AND r.id=1 AND r.role_code='SUPER_ADMIN' AND m.parent_id=@draft_parent
  AND m.menu_type=2 AND m.deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.id AND rm.menu_id=m.id);
