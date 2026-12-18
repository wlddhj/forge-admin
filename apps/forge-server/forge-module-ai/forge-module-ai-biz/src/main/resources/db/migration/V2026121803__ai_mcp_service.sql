-- 6B+ MCP 服务管理增强。无参数，在已完成 6B 的业务库运行。新增租户服务表、登记和汇总查询权限和调用类型字典，更新默认成功标签。
-- 不导入已有部署地址或令牌，不自动创建、授权、启用或探测服务。重复执行保留数据和套餐。
CREATE TABLE IF NOT EXISTS ai_mcp_service (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '服务编号',
    tenant_id bigint NOT NULL COMMENT '所属租户',
    service_code varchar(32) NOT NULL COMMENT '租户内唯一且不可修改的编码',
    display_name varchar(64) NOT NULL COMMENT '租户自定义名称',
    endpoint varchar(512) NOT NULL COMMENT '已登记的 HTTPS 地址，仅登记人员可查看',
    callback_id bigint DEFAULT NULL COMMENT '流程回执对应的回调订阅编号，汇总服务可不填',
    credential_cipher text DEFAULT NULL COMMENT '与租户、编码、地址及订阅绑定的加密凭据，删除时清除',
    catalog_json text DEFAULT NULL COMMENT '最近一次成功发现的工具名、约定指纹与本地判断，空表示未测试',
    grants_json varchar(512) NOT NULL DEFAULT '[]' COMMENT '本次登记明确授权的工具名',
    checked_at datetime DEFAULT NULL COMMENT '最近成功发现时间，修改后清空',
    revision int NOT NULL DEFAULT 1 COMMENT '编辑、发现、授权和删除的并发版本',
    create_by bigint DEFAULT NULL COMMENT '登记人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近修改时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '有效为 0，删除后置为本行编号',
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_service_code (tenant_id, service_code, deleted),
    KEY idx_mcp_service_list (tenant_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户在线登记的 MCP 服务和只读工具授权';

-- 只给标准 MCP 工具菜单添加独立按钮权限，不给现有接入管理员扩大出站和读取范围。
SET @mcp_service_menu = (SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu p ON p.id=g.parent_id AND p.id=300 AND p.route_path='/ai' AND p.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.component_path='/views/ai/mcp/index'
      AND m.route_path='/ai/mcp' AND m.permission='ai:mcp:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@mcp_service_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '登记与测试 MCP 服务' title, 'ai:mcp:register' perm, 3 seq
    UNION ALL SELECT '查询 MCP 业务汇总', 'ai:mcp:report', 4
) d WHERE @mcp_service_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND m.parent_id=@mcp_service_menu
  AND m.menu_type=2 AND m.permission IN ('ai:mcp:register','ai:mcp:report');

-- 测试和汇总也使用 SUCCESS，保留用户自行调整的字典标签。
UPDATE sys_dict_data SET dict_label='调用成功'
WHERE dict_type='ai_mcp_result' AND dict_value='SUCCESS' AND dict_label='已取得回执' AND deleted=0;

-- 只翻译本地定义的四类调用，不使用接收方提供的工具描述。
INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('MCP 调用类型', 'ai_mcp_tool', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_mcp_tool', d.title, d.val, d.seq, 'info', 1 FROM (
    SELECT '测试连接' title, 'MCP_DISCOVERY' val, 1 seq
    UNION ALL SELECT '流程回调处理回执', 'MCP_CALLBACK_RECEIPT', 2
    UNION ALL SELECT '订单积压', 'order_backlog_summary', 3
    UNION ALL SELECT '库存预警', 'inventory_alert_summary', 4
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type='ai_mcp_tool' AND e.dict_value=d.val AND e.deleted=0
);
