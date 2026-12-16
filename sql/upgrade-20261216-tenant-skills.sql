-- 1C 租户私有技能、授权和团队绑定。无参数，需先应用 1B 技能中心升级。
-- 在当前库创建五张表及角色 1 的菜单权限。可重复执行，不自动授予或绑定任何版本。
CREATE TABLE IF NOT EXISTS ai_tenant_skill (
    tenant_id bigint NOT NULL COMMENT '所属租户',
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '租户内唯一的技能编码',
    skill_name varchar(80) NOT NULL COMMENT '技能名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions text NOT NULL COMMENT '仅作为文本使用的工作方法',
    content_hash char(64) NOT NULL COMMENT '编码、名称、场景与正文的审核指纹',
    revision int NOT NULL COMMENT '每次保存和流转递增的修订号',
    state varchar(16) NOT NULL COMMENT '工作稿状态，字典 ai_skill_state',
    author_id bigint NOT NULL COMMENT '当前工作稿作者，禁止自审',
    submitter_id bigint DEFAULT NULL COMMENT '本次送审人，禁止自审',
    reviewer_id bigint DEFAULT NULL COMMENT '本次审核人',
    latest_version int NOT NULL COMMENT '最近一次发布序号，未发布为零',
    trial_report text DEFAULT NULL COMMENT '本次修订的固定样例对照试跑结果 JSON',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_code (tenant_id, skill_code, deleted),
    KEY idx_skill_state (tenant_id, state, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户私有技能及当前工作稿';

CREATE TABLE IF NOT EXISTS ai_tenant_skill_version (
    tenant_id bigint NOT NULL COMMENT '所属租户',
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '租户内唯一的技能编码',
    skill_name varchar(80) NOT NULL COMMENT '技能名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions text NOT NULL COMMENT '仅作为文本使用的工作方法',
    content_hash char(64) NOT NULL COMMENT '编码、名称、场景与正文的审核指纹',
    skill_ref varchar(64) NOT NULL COMMENT '固定引用，格式为编码@版本号',
    version_no int NOT NULL COMMENT '该编码下的发布序号',
    state varchar(16) NOT NULL COMMENT '可用、停用或撤回，字典 ai_skill_state',
    author_id bigint NOT NULL COMMENT '发布内容的作者',
    reviewer_id bigint NOT NULL COMMENT '确认该指纹的审核人',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_ref (tenant_id, skill_ref, deleted),
    UNIQUE KEY uk_skill_code_version (tenant_id, skill_code, version_no, deleted),
    KEY idx_skill_version_state (tenant_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户私有技能的不可变发布版本';

CREATE TABLE IF NOT EXISTS ai_tenant_skill_audit (
    tenant_id bigint NOT NULL COMMENT '所属租户',
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '租户私有技能编码',
    revision int NOT NULL COMMENT '操作后的工作稿修订号',
    action_code varchar(20) NOT NULL COMMENT '操作类型，字典 ai_skill_action',
    skill_ref varchar(64) DEFAULT NULL COMMENT '涉及的固定版本',
    content_hash char(64) NOT NULL COMMENT '本次操作对应的审核指纹',
    comment_text varchar(500) DEFAULT NULL COMMENT '审核意见、停用原因或试跑摘要',
    trial_report text DEFAULT NULL COMMENT '仅试跑时记录对照结果 JSON',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    KEY idx_skill_audit (tenant_id, skill_code, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户私有技能操作及审核记录';

CREATE TABLE IF NOT EXISTS ai_skill_grant (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '授权记录编号',
    tenant_id bigint NOT NULL COMMENT '被授权租户',
    skill_ref varchar(64) NOT NULL COMMENT '平台固定版本引用',
    granted tinyint NOT NULL COMMENT '是否有效，撤销保留记录',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '删除标记',
    PRIMARY KEY (id),
    KEY idx_tenant_grant (tenant_id, skill_ref, granted),
    KEY idx_version_grant (skill_ref, granted, tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能版本的租户授权记录';

CREATE TABLE IF NOT EXISTS ai_tenant_skill_binding (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '绑定记录编号',
    tenant_id bigint NOT NULL COMMENT '所属租户',
    team_id bigint NOT NULL DEFAULT 0 COMMENT '团队编号，独立 Agent 为零',
    agent_id bigint NOT NULL DEFAULT 0 COMMENT 'Agent 编号，团队主管为零',
    bindings text DEFAULT NULL COMMENT '有序技能引用 JSON，独立 Agent 空值表示继承，空数组表示不使用',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_target (tenant_id, team_id, agent_id),
    KEY idx_agent_binding (agent_id, tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户独立 Agent 和团队角色的技能绑定';

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(356, '平台技能分发', 350, '', '', '', 6, 2, 'ai:skill:grant', 1, 1, 0, 0),
(357, '租户技能', 300, '/ai/tenant-skill', '/views/ai/tenant-skill/index', 'Notebook', 10, 1, 'ai:tenant-skill:query', 1, 1, 0, 0),
(358, '私有技能编辑', 357, '', '', '', 1, 2, 'ai:tenant-skill:edit', 1, 1, 0, 0),
(359, '私有技能试跑', 357, '', '', '', 2, 2, 'ai:tenant-skill:trial', 1, 1, 0, 0),
(360, '私有技能审核', 357, '', '', '', 3, 2, 'ai:tenant-skill:review', 1, 1, 0, 0),
(361, '私有技能发布与停用', 357, '', '', '', 4, 2, 'ai:tenant-skill:publish', 1, 1, 0, 0),
(362, '私有技能紧急撤回', 357, '', '', '', 5, 2, 'ai:tenant-skill:withdraw', 1, 1, 0, 0),
(363, '租户技能绑定', 357, '', '', '', 6, 2, 'ai:tenant-skill:bind', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE id BETWEEN 356 AND 363 AND deleted = 0
    AND (permission = 'ai:skill:grant' OR permission LIKE 'ai:tenant-skill:%');
