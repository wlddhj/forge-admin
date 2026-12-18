-- 6B 只读 MCP 回执试点。无参数，在完成 6A 的业务库执行；新增租户开关、调用审计、结果字典及菜单。
-- 可重复执行。无默认接入，不保存地址、凭据、查询参数和响应，不变更套餐或现有工具授权。
CREATE TABLE IF NOT EXISTS ai_mcp_setting (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '登记编号',
    tenant_id bigint NOT NULL COMMENT '操作租户',
    service_code varchar(32) DEFAULT NULL COMMENT '服务端登记的回执服务编码，空表示关闭',
    binding_hash char(64) DEFAULT NULL COMMENT '租户、服务、地址和回调编号的绑定指纹',
    revision int NOT NULL DEFAULT 1 COMMENT '租户每次修改递增',
    window_start datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '当前限流窗口开始时间',
    call_count int NOT NULL DEFAULT 0 COMMENT '本窗口已受理查询数',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次设置时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_setting_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户只读 MCP 回执服务登记及调用窗口';

CREATE TABLE IF NOT EXISTS ai_mcp_call (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '调用审计编号',
    tenant_id bigint NOT NULL COMMENT '操作租户',
    user_id bigint NOT NULL COMMENT '当前操作人',
    request_key char(36) NOT NULL COMMENT '单次调用随机编号',
    tool_code varchar(64) NOT NULL COMMENT '本地工具编码',
    service_code varchar(32) DEFAULT NULL COMMENT '租户登记的服务编码',
    result_code varchar(24) NOT NULL COMMENT '结果分类 ai_mcp_result',
    elapsed_ms int DEFAULT NULL COMMENT '本次查询耗时毫秒',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '查询时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_request (tenant_id, request_key),
    KEY idx_mcp_recent (tenant_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MCP 只读查询最小审计';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('MCP 调用结果', 'ai_mcp_result', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_mcp_result', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '待确认' title, 'PENDING' val, 1 seq, 'info' style
    UNION ALL SELECT '已取得回执', 'SUCCESS', 2, 'success'
    UNION ALL SELECT '暂无回执', 'NOT_FOUND', 3, 'info'
    UNION ALL SELECT '接入已关闭', 'DISABLED', 4, 'info'
    UNION ALL SELECT '超出授权', 'DENIED', 5, 'warning'
    UNION ALL SELECT '已限流', 'LIMITED', 6, 'warning'
    UNION ALL SELECT '凭据不可用', 'CREDENTIAL', 7, 'danger'
    UNION ALL SELECT '查询超时', 'TIMEOUT', 8, 'danger'
    UNION ALL SELECT '响应过大', 'TOO_LARGE', 9, 'danger'
    UNION ALL SELECT '响应不符合约定', 'INVALID', 10, 'danger'
    UNION ALL SELECT '服务不可用', 'UNAVAILABLE', 11, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type='ai_mcp_result' AND e.dict_value=d.val AND e.deleted=0
);

-- 按实际路径查找唯一的标准目录，避开旧库编号冲突。仅内置平台角色获得新增权限。
SET @mcp_parent = (SELECT MIN(g.id) FROM sys_menu g JOIN sys_menu root ON root.id=g.parent_id
    WHERE root.id=300 AND root.route_path='/ai' AND root.deleted=0 AND g.route_path='/ai/automation'
      AND g.menu_type=0 AND g.component_path='Layout' AND g.deleted=0 HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT 'MCP 工具',@mcp_parent,'/ai/mcp','/views/ai/mcp/index','Connection',5,1,'ai:mcp:query',1,1,0,0
FROM DUAL WHERE @mcp_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE route_path='/ai/mcp' OR permission='ai:mcp:query');
SET @mcp_menu = (SELECT MIN(id) FROM sys_menu WHERE parent_id=@mcp_parent AND deleted=0 AND menu_type=1
    AND component_path='/views/ai/mcp/index' AND route_path='/ai/mcp' AND permission='ai:mcp:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@mcp_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '管理 MCP 接入' title, 'ai:mcp:manage' perm, 1 seq
    UNION ALL SELECT '查询外部处理回执', 'ai:mcp:use', 2
) d WHERE @mcp_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id,menu_id)
SELECT r.id,m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND @mcp_menu IS NOT NULL
  AND (m.id IN (@mcp_parent,@mcp_menu) OR (m.parent_id=@mcp_menu AND m.menu_type=2
       AND m.permission IN ('ai:mcp:manage','ai:mcp:use')));
