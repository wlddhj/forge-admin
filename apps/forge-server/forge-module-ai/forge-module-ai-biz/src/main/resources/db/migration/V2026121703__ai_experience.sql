-- 4B 经验复用。无参数，在已安装 AI 模块的业务库执行。新增候选表、状态与驳回字典、验收和审阅权限。
-- 不扫描历史运行，不创建技能或修改绑定。重复执行保留原候选，仅给既有超级管理员角色关联准确匹配的按钮。
CREATE TABLE IF NOT EXISTS ai_experience (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '候选编号',
    tenant_id bigint NOT NULL COMMENT '原运行和私有技能的业务租户',
    run_id bigint NOT NULL COMMENT '本人已验收的交互运行',
    user_id bigint NOT NULL COMMENT '原运行发起人，亦为提交人',
    title varchar(80) NOT NULL COMMENT '由白名单步骤归纳的候选名称',
    description varchar(240) NOT NULL COMMENT '适用场景，不含原问题',
    instructions varchar(800) NOT NULL COMMENT '验收时确认的通用方法，不含执行载荷',
    fingerprint char(64) NOT NULL COMMENT '来源与方法的 SHA-256 指纹',
    state varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 待审阅，ADOPTED 已采纳，REJECTED 已驳回，WITHDRAWN 已撤回',
    reason varchar(24) DEFAULT NULL COMMENT '驳回原因编码，字典 ai_experience_reason',
    reviewer_id bigint DEFAULT NULL COMMENT '采纳或驳回的审阅人',
    skill_id bigint DEFAULT NULL COMMENT '采纳后关联的本租户技能',
    skill_code varchar(48) DEFAULT NULL COMMENT '采纳时确定的技能编码',
    draft_hash char(64) DEFAULT NULL COMMENT '初始工作稿指纹，后续修改不覆盖',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '最后处理人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '本人验收并提交时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后一次处理时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，终态保留原来源唯一性',
    PRIMARY KEY (id),
    UNIQUE KEY uk_experience_run (tenant_id, run_id),
    UNIQUE KEY uk_experience_skill (tenant_id, skill_id),
    KEY idx_experience_queue (tenant_id, state, id),
    KEY idx_experience_tenant (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='已验收运行的脱敏经验及私有技能来源';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('经验候选状态', 'ai_experience_state', 1, 1),
('经验驳回原因', 'ai_experience_reason', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_experience_state' kind, '待审阅' title, 'PENDING' val, 1 seq, 'warning' style
    UNION ALL SELECT 'ai_experience_state', '已采纳', 'ADOPTED', 2, 'success'
    UNION ALL SELECT 'ai_experience_state', '已驳回', 'REJECTED', 3, 'danger'
    UNION ALL SELECT 'ai_experience_state', '已撤回', 'WITHDRAWN', 4, 'info'
    UNION ALL SELECT 'ai_experience_reason', '已有同类技能', 'DUPLICATE', 1, 'info'
    UNION ALL SELECT 'ai_experience_reason', '仅适用于个别情况', 'TOO_SPECIFIC', 2, 'info'
    UNION ALL SELECT 'ai_experience_reason', '方法依据不足', 'INSUFFICIENT', 3, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 提交入口在运行历史，审阅入口在租户技能。校验父菜单路径，避免误挂到同权限的 Agent 管理。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.id, d.title, p.id, d.seq, 2, d.code, 1, 1, 0, 0 FROM sys_menu p INNER JOIN (
    SELECT 376 id, '验收并提交经验' title, 334 parent_id, '/ai/agent/run' route, 'ai:agent:list' perm, 2 seq, 'ai:experience:submit' code
    UNION ALL SELECT 377, '审阅租户经验', 357, '/ai/tenant-skill', 'ai:tenant-skill:query', 7, 'ai:experience:review'
) d ON p.id = d.parent_id AND p.route_path = d.route AND p.permission = d.perm
WHERE p.menu_type = 1 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.code AND m.deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.menu_type = 2 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.menu_type = 1 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND ((p.id = 334 AND p.route_path = '/ai/agent/run' AND p.permission = 'ai:agent:list'
        AND m.id = 376 AND m.permission = 'ai:experience:submit')
    OR (p.id = 357 AND p.route_path = '/ai/tenant-skill' AND p.permission = 'ai:tenant-skill:query'
        AND m.id = 377 AND m.permission = 'ai:experience:review'));
