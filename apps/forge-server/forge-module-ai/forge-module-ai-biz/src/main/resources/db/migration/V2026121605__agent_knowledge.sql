-- 2B 知识与工具。无参数，完成 2A 后在当前库执行。新增授权表、风险字典及角色 1 的两个按钮，不扫描或授权已有文档。
CREATE TABLE IF NOT EXISTS ai_agent_access (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id bigint NOT NULL COMMENT '租户编号',
    agent_id bigint NOT NULL COMMENT '全局 Agent 编号，团队专家沿用其对应编号',
    user_id bigint NOT NULL COMMENT '0 为租户工具策略，正数为本人知识库',
    grants_json json NOT NULL COMMENT '工具编码数组或本人文档编号数组，空数组显式禁止',
    revision int NOT NULL DEFAULT 1 COMMENT '乐观锁版本，未配置为 0',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，撤权更新原行',
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_access (tenant_id, agent_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 租户工具白名单与用户知识库';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('Agent 工具风险', 'ai_tool_risk', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_tool_risk', d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT '只读' label, 'READ' val, 1 seq, 'success' style
    UNION ALL SELECT '受限读取', 'RESTRICTED', 2, 'warning'
    UNION ALL SELECT '高风险', 'HIGH', 3, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = 'ai_tool_risk' AND e.dict_value = d.val AND e.deleted = 0
);

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(365, '租户工具授权', 331, '', '', '', 4, 2, 'ai:agent:tools', 1, 1, 0, 0),
(366, '绑定个人知识库', 331, '', '', '', 5, 2, 'ai:agent:knowledge', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE parent_id = 331 AND deleted = 0 AND
    ((id = 365 AND permission = 'ai:agent:tools') OR (id = 366 AND permission = 'ai:agent:knowledge'));
