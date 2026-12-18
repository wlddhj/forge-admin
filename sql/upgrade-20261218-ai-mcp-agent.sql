-- 6C 通用 MCP 工具与 Agent 集成。无参数，完成 6B+ 后执行。需要 ALTER 权限。增加审计工具名、试查和对话调用权限及字典。
-- 不修改服务记录、Agent 白名单、租户套餐及普通角色。重复执行保留已有授权和字典。
SET @mcp_agent_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='remote_tool'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN remote_tool VARCHAR(128) DEFAULT NULL COMMENT ''动态查询的已授权工具名，不含参数或返回值'' AFTER tool_code');
PREPARE mcp_agent_stmt FROM @mcp_agent_ddl;
EXECUTE mcp_agent_stmt;
DEALLOCATE PREPARE mcp_agent_stmt;

SET @mcp_agent_menu = (SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu p ON p.id=g.parent_id AND p.id=300 AND p.route_path='/ai' AND p.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.component_path='/views/ai/mcp/index'
      AND m.route_path='/ai/mcp' AND m.permission='ai:mcp:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@mcp_agent_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '试查 MCP 工具' title, 'ai:mcp:debug' perm, 5 seq
    UNION ALL SELECT '在 Agent 中调用 MCP 工具', 'ai:mcp:invoke', 6
) d WHERE @mcp_agent_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND m.parent_id=@mcp_agent_menu
  AND m.menu_type=2 AND m.permission IN ('ai:mcp:debug','ai:mcp:invoke');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_mcp_tool' kind, '工具试查' title, 'MCP_TRIAL' val, 5 seq, 'info' style
    UNION ALL SELECT 'ai_mcp_tool', 'Agent 调用', 'MCP_AGENT', 6, 'info'
    UNION ALL SELECT 'ai_mcp_result', '域名解析受限', 'ADDRESS', 12, 'warning'
    UNION ALL SELECT 'ai_mcp_result', '远端查询失败', 'REMOTE_ERROR', 13, 'warning'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type=d.kind AND e.dict_value=d.val AND e.deleted=0
);
