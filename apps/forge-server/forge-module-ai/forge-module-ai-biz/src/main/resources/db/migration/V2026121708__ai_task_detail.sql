-- 5A-3 任务详情与实时进度。无参数，在已升级 5A-2 的当前库运行，需要 DDL 和 TRIGGER 权限。
-- 新增当前步骤、心跳列、任务事件和字典。部署时暂停写入，重复执行仅重建本模块的触发器，保留已登记事件。
-- 事件和原记录同事务提交，回滚或未命中条件更新时不会生成事件。任何触发器均不读取正文、凭据或审批意见。
CREATE TABLE IF NOT EXISTS ai_task_event (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '递增事件序号，允许有间隔',
    tenant_id BIGINT NOT NULL COMMENT '原记录租户',
    source_type VARCHAR(12) NOT NULL COMMENT '来源 TASK、BOT、JOB、RUN、TODO',
    source_id BIGINT NOT NULL COMMENT '原任务、执行、运行或待办编号',
    run_id BIGINT DEFAULT NULL COMMENT '关联运行，内部定位用，展示需独立授权',
    event_kind VARCHAR(24) NOT NULL COMMENT '事件类型，字典 ai_task_event_kind',
    state VARCHAR(24) DEFAULT NULL COMMENT '任务状态，步骤与审批决定使用事件类型',
    completed_count INT DEFAULT NULL COMMENT '已完成工作项，未知时为空',
    total_count INT DEFAULT NULL COMMENT '工作总量，未知时为空',
    stage VARCHAR(255) DEFAULT NULL COMMENT '原任务公开进度或步骤类型，禁止写入正文',
    event_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '事件发生时间',
    PRIMARY KEY (id),
    KEY idx_task_event_source (tenant_id,source_type,source_id,id),
    KEY idx_task_event_run (tenant_id,run_id,source_type,id),
    KEY idx_task_event_time (event_time,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 任务只追加的状态历史';

SET @heartbeat_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_task' AND COLUMN_NAME='heartbeat_time'), 'SELECT 1',
    'ALTER TABLE ai_agent_task ADD COLUMN heartbeat_time DATETIME DEFAULT NULL COMMENT ''最近执行器心跳，独立于进度和普通更新''');
PREPARE heartbeat_stmt FROM @heartbeat_ddl;
EXECUTE heartbeat_stmt;
DEALLOCATE PREPARE heartbeat_stmt;

SET @heartbeat_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND COLUMN_NAME='heartbeat_time'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN heartbeat_time DATETIME DEFAULT NULL COMMENT ''最近执行器心跳，独立于进度和普通更新''');
PREPARE heartbeat_stmt FROM @heartbeat_ddl;
EXECUTE heartbeat_stmt;
DEALLOCATE PREPARE heartbeat_stmt;

SET @heartbeat_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND COLUMN_NAME='current_step'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN current_step VARCHAR(80) DEFAULT NULL COMMENT ''进行中的步骤，仅固定分类与序号''');
PREPARE heartbeat_stmt FROM @heartbeat_ddl;
EXECUTE heartbeat_stmt;
DEALLOCATE PREPARE heartbeat_stmt;

INSERT IGNORE INTO sys_dict_type (dict_name,dict_type,status,is_system) VALUES ('AI 任务事件','ai_task_event_kind',1,1);
INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,dict_sort,list_class,status)
SELECT 'ai_task_event_kind',d.title,d.val,d.seq,d.style,1 FROM (
    SELECT '已提交' title, 'SUBMIT' val, 1 seq, 'info' style
    UNION ALL SELECT '状态变更','STATE',2,'primary'
    UNION ALL SELECT '工作进度','PROGRESS',3,'primary'
    UNION ALL SELECT '关联运行','LINK',4,'info'
    UNION ALL SELECT '执行步骤','STEP',5,'primary'
    UNION ALL SELECT '已转审批','PENDING',6,'warning'
    UNION ALL SELECT '审批通过','APPROVED',7,'success'
    UNION ALL SELECT '已驳回','REJECTED',8,'warning'
    UNION ALL SELECT '恢复执行','RESUME',9,'primary'
    UNION ALL SELECT '重新排队','RETRY',10,'info'
) d WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data e WHERE e.dict_type='ai_task_event_kind'
    AND e.dict_value=d.val AND e.deleted=0);

-- 长任务只记录工作量、公开阶段和状态变化。单纯续租或保存相同阶段不会制造进度。
DROP TRIGGER IF EXISTS ai_task_event_task_insert;
CREATE TRIGGER ai_task_event_task_insert AFTER INSERT ON ai_agent_task FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,completed_count,total_count,stage)
SELECT NEW.tenant_id,'TASK',NEW.id,'SUBMIT',NEW.status,NEW.completed_count,NEW.total_count,NEW.message
FROM DUAL WHERE NEW.deleted=0;

DROP TRIGGER IF EXISTS ai_task_event_task_update;
CREATE TRIGGER ai_task_event_task_update AFTER UPDATE ON ai_agent_task FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,completed_count,total_count,stage)
SELECT NEW.tenant_id,'TASK',NEW.id,
       CASE WHEN OLD.status='FAILED' AND NEW.status='QUEUED' THEN 'RETRY'
            WHEN NEW.status<>OLD.status THEN 'STATE' ELSE 'PROGRESS' END,
       NEW.status,NEW.completed_count,NEW.total_count,
       CASE WHEN NEW.completed_count<>OLD.completed_count AND NEW.status='RUNNING' THEN '已保存进度' ELSE NEW.message END
FROM DUAL WHERE NEW.deleted=0 AND (NEW.status<>OLD.status OR NEW.completed_count<>OLD.completed_count
    OR NOT (NEW.message <=> OLD.message));

-- 调度的排队、领取、关联运行、移交与终态在同一尝试下保留，显式重试有新的执行编号。
DROP TRIGGER IF EXISTS ai_task_event_job_insert;
CREATE TRIGGER ai_task_event_job_insert AFTER INSERT ON ai_agent_job_execution FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,run_id)
SELECT NEW.tenant_id,'JOB',NEW.id,IF(NEW.attempt_no>1,'RETRY','SUBMIT'),NEW.state,NEW.run_id
FROM DUAL WHERE NEW.deleted=0;

DROP TRIGGER IF EXISTS ai_task_event_job_update;
CREATE TRIGGER ai_task_event_job_update AFTER UPDATE ON ai_agent_job_execution FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,run_id)
SELECT NEW.tenant_id,'JOB',NEW.id,IF(NEW.state<>OLD.state,'STATE','LINK'),NEW.state,NEW.run_id
FROM DUAL WHERE NEW.deleted=0 AND (NEW.state<>OLD.state OR NOT (NEW.run_id <=> OLD.run_id));

DROP TRIGGER IF EXISTS ai_task_event_bot_insert;
CREATE TRIGGER ai_task_event_bot_insert AFTER INSERT ON ai_bot_execution FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,run_id)
SELECT NEW.tenant_id,'BOT',NEW.id,IF(NEW.attempt_no>1,'RETRY','SUBMIT'),NEW.state,NEW.run_id
FROM DUAL WHERE NEW.deleted=0;

DROP TRIGGER IF EXISTS ai_task_event_bot_update;
CREATE TRIGGER ai_task_event_bot_update AFTER UPDATE ON ai_bot_execution FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,run_id)
SELECT NEW.tenant_id,'BOT',NEW.id,IF(NEW.state<>OLD.state,'STATE','LINK'),NEW.state,NEW.run_id
FROM DUAL WHERE NEW.deleted=0 AND (NEW.state<>OLD.state OR NOT (NEW.run_id <=> OLD.run_id));

-- 运行状态由初次执行、审批恢复、命令队列和超时收尾共同写入，统一在状态真正改变时记录。
DROP TRIGGER IF EXISTS ai_task_event_run_insert;
CREATE TRIGGER ai_task_event_run_insert AFTER INSERT ON ai_agent_run FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,run_id)
SELECT NEW.tenant_id,'RUN',NEW.id,'SUBMIT',NEW.status,NEW.id FROM DUAL WHERE NEW.deleted=0;

DROP TRIGGER IF EXISTS ai_task_event_run_update;
CREATE TRIGGER ai_task_event_run_update AFTER UPDATE ON ai_agent_run FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,state,run_id)
SELECT NEW.tenant_id,'RUN',NEW.id,
       IF(OLD.status='WAITING_APPROVAL' AND NEW.status='RUNNING','RESUME','STATE'),NEW.status,NEW.id
FROM DUAL WHERE NEW.deleted=0 AND NEW.status<>OLD.status;

DROP TRIGGER IF EXISTS ai_task_event_step_insert;
CREATE TRIGGER ai_task_event_step_insert AFTER INSERT ON ai_agent_run_step FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,run_id,stage)
VALUES (NEW.tenant_id,'RUN',NEW.run_id,'STEP',NEW.run_id,
    CONCAT('步骤 ',NEW.seq,' · ',CASE NEW.step_type WHEN 'LLM' THEN '模型调用' WHEN 'TOOL' THEN '工具调用'
        WHEN 'MULTIMODAL' THEN '多模态处理' WHEN 'INTERRUPT' THEN '等待审批' WHEN 'SUPERVISOR' THEN '调度决策' ELSE '执行节点' END));

-- 待办决定不等同于任务终态。保留原待办编号，关联执行只可查看处理进度。
DROP TRIGGER IF EXISTS ai_task_event_todo_insert;
CREATE TRIGGER ai_task_event_todo_insert AFTER INSERT ON ai_agent_todo FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,run_id)
SELECT NEW.tenant_id,'TODO',NEW.id,NEW.status,NEW.run_id FROM DUAL WHERE NEW.deleted=0;

DROP TRIGGER IF EXISTS ai_task_event_todo_update;
CREATE TRIGGER ai_task_event_todo_update AFTER UPDATE ON ai_agent_todo FOR EACH ROW
INSERT INTO ai_task_event (tenant_id,source_type,source_id,event_kind,run_id)
SELECT NEW.tenant_id,'TODO',NEW.id,NEW.status,NEW.run_id FROM DUAL WHERE NEW.deleted=0 AND NEW.status<>OLD.status;
