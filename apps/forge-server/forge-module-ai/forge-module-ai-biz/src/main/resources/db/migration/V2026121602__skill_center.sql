-- 平台技能中心。向当前库添加全局技能、版本、操作记录、权限和字典，无参数，可重复执行。
-- 已有库需先完成 1A 的 ai_agent_config.skill_bindings 与 ai_agent_run.execution_profile 升级。
CREATE TABLE IF NOT EXISTS ai_skill (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '全局唯一的技能编码',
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
    UNIQUE KEY uk_skill_code (skill_code, deleted),
    KEY idx_skill_state (state, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能及当前工作稿';

CREATE TABLE IF NOT EXISTS ai_skill_version (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '全局唯一的技能编码',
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
    UNIQUE KEY uk_skill_ref (skill_ref, deleted),
    UNIQUE KEY uk_skill_code_version (skill_code, version_no, deleted),
    KEY idx_skill_version_state (state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能的不可变发布版本';

CREATE TABLE IF NOT EXISTS ai_skill_audit (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '平台技能编码',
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
    KEY idx_skill_audit (skill_code, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能操作及审核记录';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('技能状态', 'ai_skill_state', 1, 1), ('技能操作', 'ai_skill_action', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_skill_state' kind, '草稿' label, 'DRAFT' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_skill_state', '待审核', 'REVIEW', 2, 'warning'
    UNION ALL SELECT 'ai_skill_state', '已退回', 'RETURNED', 3, 'danger'
    UNION ALL SELECT 'ai_skill_state', '待发布', 'APPROVED', 4, 'primary'
    UNION ALL SELECT 'ai_skill_state', '已发布', 'PUBLISHED', 5, 'success'
    UNION ALL SELECT 'ai_skill_state', '可绑定', 'ACTIVE', 6, 'success'
    UNION ALL SELECT 'ai_skill_state', '已停用', 'DISABLED', 7, 'warning'
    UNION ALL SELECT 'ai_skill_state', '已撤回', 'WITHDRAWN', 8, 'danger'
    UNION ALL SELECT 'ai_skill_action', '保存草稿', 'EDIT', 1, 'info'
    UNION ALL SELECT 'ai_skill_action', '对照试跑', 'TRIAL', 2, 'info'
    UNION ALL SELECT 'ai_skill_action', '送审', 'SUBMIT', 3, 'info'
    UNION ALL SELECT 'ai_skill_action', '审核通过', 'APPROVE', 4, 'info'
    UNION ALL SELECT 'ai_skill_action', '退回', 'RETURN', 5, 'info'
    UNION ALL SELECT 'ai_skill_action', '发布版本', 'PUBLISH', 6, 'info'
    UNION ALL SELECT 'ai_skill_action', '停用版本', 'DISABLE', 7, 'info'
    UNION ALL SELECT 'ai_skill_action', '紧急撤回', 'WITHDRAW', 8, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(350, '技能中心', 300, '/ai/skill', '/views/ai/skill/index', 'Collection', 9, 1, 'ai:skill:query', 1, 1, 0, 0),
(351, '技能编辑', 350, '', '', '', 1, 2, 'ai:skill:edit', 1, 1, 0, 0),
(352, '技能试跑', 350, '', '', '', 2, 2, 'ai:skill:trial', 1, 1, 0, 0),
(353, '技能审核', 350, '', '', '', 3, 2, 'ai:skill:review', 1, 1, 0, 0),
(354, '技能发布与停用', 350, '', '', '', 4, 2, 'ai:skill:publish', 1, 1, 0, 0),
(355, '技能紧急撤回', 350, '', '', '', 5, 2, 'ai:skill:withdraw', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE id BETWEEN 350 AND 355 AND permission LIKE 'ai:skill:%' AND deleted = 0;
