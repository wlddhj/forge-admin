-- 5B-1.2 租户试点实效和正式发布。无参数，选中已安装 5B-1+ 的业务库后执行，需 ALTER 及菜单、字典写权限。
-- 可重入。保留在途试点和原配置，历史运行没有可信归属，不回填。所有节点升级后再开放发布权限。
SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND COLUMN_NAME='pilot_batch_id'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN pilot_batch_id BIGINT DEFAULT NULL COMMENT ''实际使用试点配置的评测批次，其他运行为空''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND COLUMN_NAME='released_agent_id'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD COLUMN released_agent_id BIGINT DEFAULT NULL COMMENT ''仅现行正式版占用，每个租户和 Agent 的每个因素限一版''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND COLUMN_NAME='previous_release_id'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD COLUMN previous_release_id BIGINT DEFAULT NULL COMMENT ''被替代的同因素正式批次，撤回时恢复''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND COLUMN_NAME='release_guidance'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD COLUMN release_guidance MEDIUMTEXT DEFAULT NULL COMMENT ''正式版累计附加指导，不含平台指令''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND COLUMN_NAME='release_by'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD COLUMN release_by BIGINT DEFAULT NULL COMMENT ''正式发布人''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND COLUMN_NAME='release_time'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD COLUMN release_time DATETIME DEFAULT NULL COMMENT ''正式发布时间''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND COLUMN_NAME='release_note'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD COLUMN release_note VARCHAR(300) DEFAULT NULL COMMENT ''正式发布依据''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND COLUMN_NAME='pilot_metrics'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD COLUMN pilot_metrics TEXT DEFAULT NULL COMMENT ''结束试点时的真实运行统计快照，历史批次可为空''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND INDEX_NAME='idx_run_pilot'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD INDEX idx_run_pilot (tenant_id,pilot_batch_id,agent_id,deleted)');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_batch' AND INDEX_NAME='uk_eval_release'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_batch ADD UNIQUE INDEX uk_eval_release (tenant_id,released_agent_id,factor)');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

START TRANSACTION;
INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,dict_sort,list_class,status)
SELECT t.dict_type,d.title,d.val,d.seq,d.style,1 FROM sys_dict_type t CROSS JOIN (
    SELECT '已发布' title, 'RELEASED' val, 4 seq, 'success' style
    UNION ALL SELECT '已替代','SUPERSEDED',5,'info'
) d WHERE t.dict_type='ai_evaluation_pilot' AND t.deleted=0 AND t.is_system=1
    AND NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type=t.dict_type AND x.dict_value=d.val AND x.deleted=0);

-- 仅在标准评测菜单下新增独立权限。已有试点权限不自动获得正式发布权。
SET @release_menu = (SELECT MIN(id) FROM sys_menu WHERE deleted=0 AND menu_type=1
    AND component_path='/views/ai/evaluation/index' AND route_path='/ai/evaluation' AND permission='ai:evaluation:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT '正式发布与撤回',@release_menu,'','','',7,2,'ai:evaluation:release',1,1,0,0 FROM DUAL
WHERE @release_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:evaluation:release');
INSERT IGNORE INTO sys_role_menu (role_id,menu_id)
SELECT r.id,m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND m.parent_id=@release_menu
    AND m.menu_type=2 AND m.permission='ai:evaluation:release';
COMMIT;
