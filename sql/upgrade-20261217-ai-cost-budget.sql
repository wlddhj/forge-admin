-- 5B-2 成本与预算治理。无参数，在现有 AI 业务库中执行，需建表和菜单、角色、字典写权限。
-- 新增三张租户表，登记成本中心、权限和状态字典。可重复执行，不倒推历史账单，不启用硬限额。
-- 存量价格从纳入账本时生效，重复升级保留原计价版本。
SET @cost_price_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'ai_model_config' AND column_name = 'price_time'),
    'SELECT 1', 'ALTER TABLE ai_model_config ADD COLUMN price_time DATETIME(6) DEFAULT NULL COMMENT ''当前单价生效时间'' AFTER output_price');
PREPARE cost_price_stmt FROM @cost_price_ddl;
EXECUTE cost_price_stmt;
DEALLOCATE PREPARE cost_price_stmt;
UPDATE ai_model_config SET price_time = NOW(6), update_time = update_time WHERE price_time IS NULL;

CREATE TABLE IF NOT EXISTS ai_cost_budget (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL COMMENT '所属租户编号',
    model_id BIGINT NOT NULL COMMENT '模型编号，0 为租户总预算',
    amount DECIMAL(20,9) DEFAULT NULL COMMENT '每月预算人民币元，空表示仅计量',
    warning_percent INT NOT NULL COMMENT '提醒比例，1 到 100',
    is_hard TINYINT NOT NULL COMMENT '启用金额硬限额时为 1',
    revision INT NOT NULL COMMENT '配置版本，每次修改加一',
    create_by BIGINT DEFAULT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '更新人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，财务记录不提供删除操作',
    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_budget (tenant_id,model_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 成本周期预算策略';

CREATE TABLE IF NOT EXISTS ai_cost_period (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL COMMENT '所属租户编号',
    model_id BIGINT NOT NULL COMMENT '模型编号，0 为租户合计',
    month_start DATE NOT NULL COMMENT '上海时区账期首日',
    spent DECIMAL(24,9) NOT NULL DEFAULT 0 COMMENT '已结算金额，元',
    reserved DECIMAL(24,9) NOT NULL DEFAULT 0 COMMENT '在途和待核对的预留金额，元',
    uncovered INT NOT NULL DEFAULT 0 COMMENT '无法定价且尚未核对的调用数',
    pending_count INT NOT NULL DEFAULT 0 COMMENT '待核对的调用数',
    create_by BIGINT DEFAULT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '更新人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，财务记录不提供删除操作',
    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_period (tenant_id,month_start,model_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 成本月度累计，按上海时间分月';

CREATE TABLE IF NOT EXISTS ai_cost_call (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL COMMENT '所属租户编号',
    call_key CHAR(36) NOT NULL COMMENT '服务端单次调用唯一键，重复回调按此去重',
    month_start DATE NOT NULL COMMENT '调用开始所在月份首日，上海时间',
    user_id BIGINT NOT NULL COMMENT '执行用户，0 为系统任务',
    source VARCHAR(24) NOT NULL COMMENT '调用来源，字典 ai_cost_source',
    model_id BIGINT NOT NULL COMMENT '实际调用的模型编号',
    model_name VARCHAR(128) NOT NULL COMMENT '模型名称快照',
    agent_id BIGINT DEFAULT NULL COMMENT '独立业务 Agent 或团队成员编号',
    team_id BIGINT DEFAULT NULL COMMENT '团队编号',
    run_id BIGINT DEFAULT NULL COMMENT '实际运行编号',
    task_id BIGINT DEFAULT NULL COMMENT '后台任务编号',
    bot_id BIGINT DEFAULT NULL COMMENT 'BOT 岗位编号',
    job_id BIGINT DEFAULT NULL COMMENT 'AI 定时任务编号',
    execution_id BIGINT DEFAULT NULL COMMENT 'BOT 或定时任务本次执行编号',
    attempt_no INT DEFAULT NULL COMMENT '调度窗口内的尝试序号，从 1 开始',
    batch_id BIGINT DEFAULT NULL COMMENT '评测批次编号',
    skill_refs TEXT COMMENT '有序技能版本标签，竖线分隔，账单按调用去重',
    price_version CHAR(64) NOT NULL COMMENT '模型及单价和生效时间摘要',
    price_time DATETIME(6) DEFAULT NULL COMMENT '采用的模型配置修订生效时间，历史模型可空',
    input_price DECIMAL(10,6) DEFAULT NULL COMMENT '输入元每千 token，非正数为未配置',
    output_price DECIMAL(10,6) DEFAULT NULL COMMENT '输出元每千 token，非正数为未配置',
    input_tokens BIGINT DEFAULT NULL COMMENT '输入 token，缺失时为空或估算',
    output_tokens BIGINT DEFAULT NULL COMMENT '输出 token，缺失时为空或估算',
    usage_type VARCHAR(16) NOT NULL COMMENT '用量来源，字典 ai_cost_usage',
    state VARCHAR(16) NOT NULL COMMENT '记账状态，字典 ai_cost_state',
    reserved DECIMAL(24,9) NOT NULL COMMENT '本次原始预留金额，元。无单价时为 0',
    amount DECIMAL(24,9) DEFAULT NULL COMMENT '已结算人民币元，空表示费用未知',
    is_success TINYINT DEFAULT NULL COMMENT '上游请求成功为 1，尚未返回或未发出为空',
    duration_ms BIGINT DEFAULT NULL COMMENT '模型调用耗时，毫秒',
    sent_time DATETIME DEFAULT NULL COMMENT '交给模型传输层的时间',
    finish_time DATETIME DEFAULT NULL COMMENT '调用收尾时间',
    resolve_note VARCHAR(300) DEFAULT NULL COMMENT '人工核对依据',
    resolve_time DATETIME DEFAULT NULL COMMENT '人工核对时间',
    resolve_by BIGINT DEFAULT NULL COMMENT '人工核对人员编号',
    create_by BIGINT DEFAULT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '更新人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，财务记录不提供删除操作',
    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_call (tenant_id,call_key),
    KEY idx_cost_model (tenant_id,month_start,model_id,id),
    KEY idx_cost_user (tenant_id,month_start,user_id,id),
    KEY idx_cost_pending (tenant_id,state,month_start,id),
    KEY idx_cost_agent (tenant_id,agent_id,month_start),
    KEY idx_cost_bot (tenant_id,bot_id,month_start),
    KEY idx_cost_run (tenant_id,run_id),
    KEY idx_cost_batch (tenant_id,batch_id),
    KEY idx_cost_task (tenant_id,task_id),
    KEY idx_cost_platform (month_start,tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 单次模型调用账单，只保存用量与归属';

START TRANSACTION;
INSERT IGNORE INTO sys_dict_type (dict_name,dict_type,status,is_system) VALUES
    ('AI 成本记账状态','ai_cost_state',1,1),
    ('AI 成本用量来源','ai_cost_usage',1,1),
    ('AI 成本调用来源','ai_cost_source',1,1);
INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,dict_sort,list_class,status)
SELECT d.kind,d.title,d.val,d.seq,d.style,1 FROM (
    SELECT 'ai_cost_state' kind, '已预留' title, 'RESERVED' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_cost_state' kind, '已发送' title, 'SENT' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_state' kind, '已结算' title, 'SETTLED' val, 3 seq, 'success' style
    UNION ALL SELECT 'ai_cost_state' kind, '待核对' title, 'PENDING' val, 4 seq, 'warning' style
    UNION ALL SELECT 'ai_cost_state' kind, '已释放' title, 'RELEASED' val, 5 seq, 'info' style
    UNION ALL SELECT 'ai_cost_state' kind, '已核对' title, 'ADJUSTED' val, 6 seq, 'success' style
    UNION ALL SELECT 'ai_cost_usage' kind, '实际' title, 'ACTUAL' val, 1 seq, 'success' style
    UNION ALL SELECT 'ai_cost_usage' kind, '估算' title, 'ESTIMATED' val, 2 seq, 'warning' style
    UNION ALL SELECT 'ai_cost_usage' kind, '缺失' title, 'MISSING' val, 3 seq, 'info' style
    UNION ALL SELECT 'ai_cost_source' kind, '普通对话' title, 'CHAT' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, '会话标题' title, 'TITLE' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, 'Agent' title, 'AGENT' val, 3 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, 'BOT' title, 'BOT' val, 4 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, '定时任务' title, 'JOB' val, 5 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, '评测' title, 'EVALUATION' val, 6 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, '能力试跑' title, 'TRIAL' val, 7 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, '文本服务' title, 'TEXT' val, 8 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, '文档摘要' title, 'DOCUMENT' val, 9 seq, 'primary' style
    UNION ALL SELECT 'ai_cost_source' kind, '模型探测' title, 'PROBE' val, 10 seq, 'primary' style
) d WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type=d.kind AND x.dict_value=d.val AND x.deleted=0);

-- 复用唯一的标准监控目录，冲突时不接管旧菜单。仅授予内置平台角色，租户由套餐和角色另行分配。
SET @cost_parent = (SELECT MIN(g.id) FROM sys_menu g JOIN sys_menu root ON root.id=g.parent_id
    WHERE root.id=300 AND root.route_path='/ai' AND root.deleted=0 AND g.route_path='/ai/monitor'
      AND g.menu_type=0 AND g.component_path='Layout' AND g.deleted=0 HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT '成本与预算',@cost_parent,'/ai/cost','/views/ai/cost/index','Wallet',4,1,'ai:cost:query',1,1,0,0
FROM DUAL WHERE @cost_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE route_path='/ai/cost' OR permission='ai:cost:query');
SET @cost_menu = (SELECT MIN(id) FROM sys_menu WHERE parent_id=@cost_parent AND deleted=0 AND menu_type=1
    AND component_path='/views/ai/cost/index' AND route_path='/ai/cost' AND permission='ai:cost:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@cost_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '租户账单与预警' title, 'ai:cost:tenant' perm, 1 seq
    UNION ALL SELECT '管理月预算' title, 'ai:cost:budget' perm, 2 seq
    UNION ALL SELECT '核对调用账单' title, 'ai:cost:resolve' perm, 3 seq
    UNION ALL SELECT '平台账单汇总' title, 'ai:cost:platform' perm, 4 seq
) d WHERE @cost_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id,menu_id)
SELECT r.id,m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND @cost_menu IS NOT NULL
  AND (m.id IN (@cost_parent,@cost_menu) OR (m.parent_id=@cost_menu AND m.menu_type=2
       AND m.permission IN ('ai:cost:tenant','ai:cost:budget','ai:cost:resolve','ai:cost:platform')));
COMMIT;
