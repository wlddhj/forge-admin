-- 4B+ 经验复用增强。无参数，在已安装 4B 和 5B-2 的业务库执行。
-- 新增个人方法、贡献授权、平台副本、权限和字典。允许多个候选合并为同一工作稿，不导出既有候选或修改技能绑定。
CREATE TABLE IF NOT EXISTS ai_personal_method (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '个人方法编号',
    tenant_id bigint NOT NULL COMMENT '当前租户',
    user_id bigint NOT NULL COMMENT '仅限本人管理和使用',
    run_id bigint NOT NULL COMMENT '本人来源运行',
    title varchar(80) NOT NULL COMMENT '方法名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions varchar(800) NOT NULL COMMENT '已确认的白名单步骤',
    fingerprint char(64) NOT NULL COMMENT '来源和确认内容指纹',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '保存时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '删除时置为本行编号，可再次保存',
    PRIMARY KEY (id),
    UNIQUE KEY uk_method_source (tenant_id, user_id, run_id, deleted),
    KEY idx_method_owner (tenant_id, user_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本人按需使用的操作方法';

CREATE TABLE IF NOT EXISTS ai_experience_contribution (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '租户内贡献申请编号',
    tenant_id bigint NOT NULL COMMENT '授权租户',
    user_id bigint NOT NULL COMMENT '本人主动申请，独立于首次分享',
    candidate_id bigint NOT NULL COMMENT '已采纳的原候选，每份只可申请一次',
    fingerprint char(64) NOT NULL COMMENT '本人另行确认的候选指纹',
    state varchar(24) NOT NULL COMMENT '授权状态，字典 ai_contribution_state',
    reviewer_id bigint DEFAULT NULL COMMENT '租户授权人',
    copy_id bigint DEFAULT NULL COMMENT '仅授权通过后单向关联平台副本',
    batch_id bigint DEFAULT NULL COMMENT '授权时核对的本租户评测批次',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '本人另行同意时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后处理时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，终态保留防重放',
    PRIMARY KEY (id),
    UNIQUE KEY uk_contribution_candidate (tenant_id, candidate_id),
    KEY idx_contribution_review (tenant_id, deleted, state, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户内经验贡献授权凭证';

CREATE TABLE IF NOT EXISTS ai_experience_copy (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '独立的平台副本编号',
    title varchar(80) NOT NULL COMMENT '通用方法名称',
    description varchar(240) NOT NULL COMMENT '通用适用场景',
    instructions varchar(800) NOT NULL COMMENT '重新生成的白名单步骤',
    fingerprint char(64) NOT NULL COMMENT '通用内容及匿名评测摘要指纹',
    samples int NOT NULL COMMENT '成对评测样本数',
    base_pass int NOT NULL COMMENT '基准自动通过数',
    candidate_pass int NOT NULL COMMENT '候选自动通过数',
    salt char(36) NOT NULL COMMENT '每份副本独立的回避校验随机值',
    author_guard char(64) NOT NULL COMMENT '贡献者回避校验值，仅供审阅鉴权',
    approver_guard char(64) NOT NULL COMMENT '租户授权人回避校验值，仅供审阅鉴权',
    state varchar(24) NOT NULL COMMENT '平台审阅状态，字典 ai_contribution_state',
    reviewer_id bigint DEFAULT NULL COMMENT '平台审阅人',
    skill_id bigint DEFAULT NULL COMMENT '平台工作稿编号',
    skill_code varchar(48) DEFAULT NULL COMMENT '平台技能编码',
    draft_hash char(64) DEFAULT NULL COMMENT '平台初始工作稿指纹',
    create_by bigint DEFAULT NULL COMMENT '系统生成，禁止写入租户身份',
    update_by bigint DEFAULT NULL COMMENT '平台处理人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '副本生成时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后处理时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_copy_review (deleted, state, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='仅含已授权通用方法和匿名评测计数的平台副本';

-- 既有来源唯一约束保留，合并时两份独立审阅记录可指向同一技能。
SET @experience_index = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'ai_experience' AND index_name = 'uk_experience_skill'),
    'ALTER TABLE ai_experience DROP INDEX uk_experience_skill, ADD INDEX idx_experience_skill (tenant_id, skill_id)',
    'SELECT 1');
PREPARE experience_change FROM @experience_index;
EXECUTE experience_change;
DEALLOCATE PREPARE experience_change;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('经验贡献状态', 'ai_contribution_state', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_contribution_state', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '待租户授权' title, 'REQUESTED' val, 1 seq, 'warning' style
    UNION ALL SELECT '本人已撤回', 'WITHDRAWN', 2, 'info'
    UNION ALL SELECT '租户已拒绝', 'DENIED', 3, 'danger'
    UNION ALL SELECT '租户已授权', 'AUTHORIZED', 4, 'success'
    UNION ALL SELECT '待平台审阅', 'PENDING', 5, 'warning'
    UNION ALL SELECT '平台已驳回', 'REJECTED', 6, 'danger'
    UNION ALL SELECT '已转平台工作稿', 'ADOPTED', 7, 'success'
) d WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data e
    WHERE e.dict_type = 'ai_contribution_state' AND e.dict_value = d.val AND e.deleted = 0);

-- 仅向原菜单增加按钮。不扩展租户套餐，超级管理员角色仍需通过服务端的身份及本人回避检查。
INSERT INTO sys_menu (menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.title, p.id, d.seq, 2, d.perm, 1, 1, 0, 0 FROM sys_menu p INNER JOIN (
    SELECT 334 pid, '/ai/agent/run' route, 'ai:agent:list' parent_perm, 'AI 辅助提炼' title, 3 seq, 'ai:experience:assist' perm
    UNION ALL SELECT 334, '/ai/agent/run', 'ai:agent:list', '申请贡献通用方法', 4, 'ai:experience:contribute'
    UNION ALL SELECT 357, '/ai/tenant-skill', 'ai:tenant-skill:query', '授权经验贡献', 8, 'ai:experience:authorize'
    UNION ALL SELECT 350, '/ai/skill', 'ai:skill:query', '审阅平台经验', 8, 'ai:experience:platform'
) d ON p.id = d.pid AND p.route_path = d.route AND p.permission = d.parent_perm
WHERE p.menu_type = 1 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.perm AND m.deleted = 0);
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.menu_type = 2 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.menu_type = 1 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND ((p.id = 334 AND p.route_path = '/ai/agent/run' AND p.permission = 'ai:agent:list'
        AND m.permission IN ('ai:experience:assist','ai:experience:contribute'))
    OR (p.id = 357 AND p.route_path = '/ai/tenant-skill' AND p.permission = 'ai:tenant-skill:query'
        AND m.permission = 'ai:experience:authorize')
    OR (p.id = 350 AND p.route_path = '/ai/skill' AND p.permission = 'ai:skill:query'
        AND m.permission = 'ai:experience:platform'));
