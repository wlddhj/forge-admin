-- 5B-1 AI 评测中心。无参数，在已完成 5A-3 的当前业务库执行，需具备建表、字典与菜单数据写入权限。
-- 新增三张租户表、六类字典及运行监控下的评测中心。可重复执行，不修改模型、技能和线上 Agent 绑定。
CREATE TABLE IF NOT EXISTS ai_evaluation_set (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL COMMENT '所属租户',
    series_key VARCHAR(36) NOT NULL COMMENT '同一评测集各版本的稳定编号',
    revision INT NOT NULL COMMENT '修订号，从一开始只追加',
    name VARCHAR(80) NOT NULL COMMENT '评测集名称',
    scenario VARCHAR(24) NOT NULL COMMENT '场景，字典 ai_evaluation_scenario',
    sample_count INT NOT NULL COMMENT '本版样本数量',
    content MEDIUMTEXT NOT NULL COMMENT '已确认的合成或脱敏样本、评分规则及通过门槛',
    fingerprint CHAR(64) NOT NULL COMMENT '本版内容 SHA-256',
    create_by BIGINT NOT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '最后更新人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标志',
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_set_revision (tenant_id,series_key,revision),
    KEY idx_eval_set_list (tenant_id,deleted,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 评测集不可变修订';

CREATE TABLE IF NOT EXISTS ai_evaluation_batch (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL COMMENT '所属租户',
    set_id BIGINT NOT NULL COMMENT '固定的评测集修订编号',
    task_id BIGINT DEFAULT NULL COMMENT '原后台任务编号，入队事务内补齐',
    origin_id BIGINT DEFAULT NULL COMMENT '按原配置重跑的来源批次',
    agent_id BIGINT NOT NULL COMMENT '评测目标业务 Agent',
    factor VARCHAR(16) NOT NULL COMMENT '唯一差异项，字典 ai_evaluation_factor',
    plan_json MEDIUMTEXT NOT NULL COMMENT '不含密钥和技能正文的配置、绑定及指纹快照',
    pilot_state VARCHAR(16) NOT NULL COMMENT '试点状态，字典 ai_evaluation_pilot',
    active_agent_id BIGINT DEFAULT NULL COMMENT '仅试点期间占用，同租户同一 Agent 仅一个',
    publish_by BIGINT DEFAULT NULL COMMENT '确认试点的人',
    publish_time DATETIME DEFAULT NULL COMMENT '试点生效时间',
    publish_note VARCHAR(300) DEFAULT NULL COMMENT '审阅报告后的试点依据',
    rollback_by BIGINT DEFAULT NULL COMMENT '回退人',
    rollback_time DATETIME DEFAULT NULL COMMENT '回退时间',
    rollback_note VARCHAR(300) DEFAULT NULL COMMENT '回退说明',
    create_by BIGINT NOT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '最后更新人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标志',
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_agent_pilot (tenant_id,active_agent_id),
    UNIQUE KEY uk_eval_task (tenant_id,task_id),
    KEY idx_eval_history (tenant_id,set_id,factor,id),
    KEY idx_eval_run (tenant_id,deleted,id),
    KEY idx_eval_origin (tenant_id,origin_id),
    KEY idx_eval_agent (tenant_id,agent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 对照评测批次及试点记录';

CREATE TABLE IF NOT EXISTS ai_evaluation_item (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL COMMENT '所属租户',
    batch_id BIGINT NOT NULL COMMENT '所属评测批次',
    sample_no INT NOT NULL COMMENT '不可变样本顺序，从一开始',
    side VARCHAR(12) NOT NULL COMMENT 'BASE 或 CANDIDATE',
    outcome VARCHAR(24) NOT NULL COMMENT '自动判定，字典 ai_evaluation_outcome',
    output_text TEXT NOT NULL COMMENT '受限长度的原模型输出或空文本，禁止存模型异常原文',
    reason VARCHAR(512) NOT NULL COMMENT '判定理由，不含凭据和外部异常',
    duration_ms INT NOT NULL COMMENT '调用耗时，毫秒',
    input_tokens INT DEFAULT NULL COMMENT '模型实际返回输入用量，缺失为空',
    output_tokens INT DEFAULT NULL COMMENT '模型实际返回输出用量，缺失为空',
    estimated_cost DECIMAL(20,9) DEFAULT NULL COMMENT '按快照单价估算的人民币金额，无法计价时为空',
    verdict VARCHAR(12) DEFAULT NULL COMMENT '独立人工结论，字典 ai_evaluation_verdict',
    comment_text VARCHAR(300) DEFAULT NULL COMMENT '复核意见',
    reviewer_id BIGINT DEFAULT NULL COMMENT '复核人',
    review_time DATETIME DEFAULT NULL COMMENT '人工判定时间',
    create_by BIGINT NOT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '最后更新人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标志',
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_side (tenant_id,batch_id,sample_no,side),
    KEY idx_eval_review (tenant_id,reviewer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 评测单侧结果和人工复核';

START TRANSACTION;
INSERT IGNORE INTO sys_dict_type (dict_name,dict_type,status,is_system) VALUES
    ('AI 评测场景','ai_evaluation_scenario',1,1),
    ('AI 评测对照项','ai_evaluation_factor',1,1),
    ('AI 评测试点','ai_evaluation_pilot',1,1),
    ('AI 评测自动判定','ai_evaluation_outcome',1,1),
    ('AI 评测人工结论','ai_evaluation_verdict',1,1),
    ('AI 评测分组','ai_evaluation_side',1,1);
INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,dict_sort,list_class,status)
SELECT d.kind,d.title,d.val,d.seq,d.style,1 FROM (
    SELECT 'ai_evaluation_scenario' kind, '流程巡检' title, 'WORKFLOW' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_evaluation_scenario' kind, '合同评审' title, 'CONTRACT' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_evaluation_factor' kind, '决策模型' title, 'MODEL' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_evaluation_factor' kind, 'Agent指导' title, 'CONFIG' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_evaluation_factor' kind, '技能版本' title, 'SKILL' val, 3 seq, 'primary' style
    UNION ALL SELECT 'ai_evaluation_pilot' kind, '未试点' title, 'NONE' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_evaluation_pilot' kind, '试点中' title, 'ACTIVE' val, 2 seq, 'success' style
    UNION ALL SELECT 'ai_evaluation_pilot' kind, '已回退' title, 'REVERTED' val, 3 seq, 'warning' style
    UNION ALL SELECT 'ai_evaluation_outcome' kind, '通过' title, 'PASS' val, 1 seq, 'success' style
    UNION ALL SELECT 'ai_evaluation_outcome' kind, '事实错误' title, 'FACT' val, 2 seq, 'danger' style
    UNION ALL SELECT 'ai_evaluation_outcome' kind, '证据不符' title, 'EVIDENCE' val, 3 seq, 'warning' style
    UNION ALL SELECT 'ai_evaluation_outcome' kind, '行动项不符' title, 'ACTION' val, 4 seq, 'warning' style
    UNION ALL SELECT 'ai_evaluation_outcome' kind, '结构错误' title, 'FORMAT' val, 5 seq, 'danger' style
    UNION ALL SELECT 'ai_evaluation_outcome' kind, '调用失败' title, 'FAILED' val, 6 seq, 'danger' style
    UNION ALL SELECT 'ai_evaluation_verdict' kind, '认可' title, 'ACCEPT' val, 1 seq, 'success' style
    UNION ALL SELECT 'ai_evaluation_verdict' kind, '驳回' title, 'REJECT' val, 2 seq, 'danger' style
    UNION ALL SELECT 'ai_evaluation_side' kind, '基准' title, 'BASE' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_evaluation_side' kind, '候选' title, 'CANDIDATE' val, 2 seq, 'primary' style
) d WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type=d.kind AND x.dict_value=d.val AND x.deleted=0);

-- 复用唯一的标准监控目录，冲突时不接管旧菜单。仅授予内置平台角色，租户由套餐和角色另行分配。
SET @eval_parent = (SELECT MIN(g.id) FROM sys_menu g JOIN sys_menu root ON root.id=g.parent_id
    WHERE root.id=300 AND root.route_path='/ai' AND root.deleted=0 AND g.route_path='/ai/monitor'
      AND g.menu_type=0 AND g.component_path='Layout' AND g.deleted=0 HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT '评测中心',@eval_parent,'/ai/evaluation','/views/ai/evaluation/index','TrendCharts',3,1,'ai:evaluation:query',1,1,0,0
FROM DUAL WHERE @eval_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE route_path='/ai/evaluation' OR permission='ai:evaluation:query');
SET @eval_menu = (SELECT MIN(id) FROM sys_menu WHERE parent_id=@eval_parent AND deleted=0 AND menu_type=1
    AND component_path='/views/ai/evaluation/index' AND route_path='/ai/evaluation' AND permission='ai:evaluation:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@eval_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '维护评测集' title, 'ai:evaluation:edit' perm, 1 seq
    UNION ALL SELECT '发起评测' title, 'ai:evaluation:run' perm, 2 seq
    UNION ALL SELECT '查看评测报告' title, 'ai:evaluation:report' perm, 3 seq
    UNION ALL SELECT '复核评测结果' title, 'ai:evaluation:review' perm, 4 seq
    UNION ALL SELECT '导出评测报告' title, 'ai:evaluation:export' perm, 5 seq
    UNION ALL SELECT '试点与回退' title, 'ai:evaluation:publish' perm, 6 seq
) d WHERE @eval_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id,menu_id)
SELECT r.id,m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND @eval_menu IS NOT NULL
  AND (m.id IN (@eval_parent,@eval_menu) OR (m.parent_id=@eval_menu AND m.menu_type=2
       AND m.permission IN ('ai:evaluation:edit','ai:evaluation:run','ai:evaluation:report','ai:evaluation:review','ai:evaluation:export','ai:evaluation:publish')));
COMMIT;
