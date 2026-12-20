-- 7B-1。无参数，在已完成 MCP 调用追踪的业务库执行。新增租户服务身份、调用归属及预算索引、按钮权限和调用来源。
-- 可重复执行，不创建身份、不授予外部工具、不修改旧岗位或历史调用。先升级数据库再更新应用。
CREATE TABLE IF NOT EXISTS ai_bot_identity (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '不可登录的 BOT 服务身份编号',
    tenant_id bigint NOT NULL COMMENT '归属租户',
    identity_name varchar(80) NOT NULL COMMENT '租户内唯一名称',
    enabled tinyint NOT NULL DEFAULT 0 COMMENT '是否允许服务身份调用，默认关闭',
    daily_limit int NOT NULL COMMENT '上海自然日内允许发起的 MCP 尝试次数',
    bindings_json text NOT NULL COMMENT '已确认的授权工具编码和服务版本，不含令牌或请求参数',
    revision int NOT NULL DEFAULT 1 COMMENT '授权版本，修改或停用后递增',
    create_by bigint NOT NULL COMMENT '配置创建人',
    update_by bigint NOT NULL COMMENT '最后修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_bot_identity_name (tenant_id, identity_name),
    KEY idx_bot_identity_list (tenant_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='BOT 租户服务身份与独立 MCP 调用授权';

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='bot_identity_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN bot_identity_id BIGINT DEFAULT NULL COMMENT ''BOT 服务身份，其他来源为空''');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='bot_revision'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN bot_revision INT DEFAULT NULL COMMENT ''本次调用的身份授权版本''');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='budget_date'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN budget_date DATE DEFAULT NULL COMMENT ''BOT 准入时的上海预算日期''');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='idx_mcp_bot_budget'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD INDEX idx_mcp_bot_budget (tenant_id, bot_identity_id, budget_date, deleted)');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

-- 只挂到已识别的 BOT 页面，不向普通角色或租户套餐批量授予权限。
SET @bot_identity_menu = (SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu p ON p.id=g.parent_id AND p.id=300 AND p.route_path='/ai' AND p.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.component_path='/views/ai/bot/index'
      AND m.route_path='/ai/bot' AND m.permission='ai:bot:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT '管理 BOT 服务身份',@bot_identity_menu,'','','',7,2,'ai:bot:identity',1,1,0,0
WHERE @bot_identity_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot:identity');
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id,m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND m.parent_id=@bot_identity_menu
  AND m.menu_type=2 AND m.permission='ai:bot:identity';

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_mcp_tool','BOT 调用','MCP_BOT',7,'info',1
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type='ai_mcp_tool' AND dict_value='MCP_BOT' AND deleted=0);
