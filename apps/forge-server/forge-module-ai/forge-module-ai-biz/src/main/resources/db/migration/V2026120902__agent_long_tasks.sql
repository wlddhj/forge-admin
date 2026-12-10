-- 创建共享 Agent 后台任务表，并复制旧合同起草任务。执行前停止旧版服务的写入和调度。
-- 保留原任务 ID、检查点和结果。旧表仍在原处，重复执行不会覆盖已经迁入的任务。
CREATE TABLE IF NOT EXISTS `ai_agent_task` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '任务ID',
    `tenant_id`         BIGINT       NOT NULL DEFAULT 1 COMMENT '任务所在租户',
    `user_id`           BIGINT       NOT NULL COMMENT '发起人ID',
    `task_type`         VARCHAR(80)  NOT NULL COMMENT '已注册的任务类型',
    `scope_key`         VARCHAR(80)  NOT NULL COMMENT '业务授权和查询范围',
    `subject_key`       VARCHAR(80)  NOT NULL COMMENT '业务对象键',
    `title`             VARCHAR(100) NOT NULL COMMENT '任务列表标题',
    `status`            VARCHAR(16)  NOT NULL DEFAULT 'QUEUED' COMMENT '状态：QUEUED、RUNNING、SUCCEEDED、FAILED',
    `completed_count`   INT          NOT NULL DEFAULT 0 COMMENT '已保存的工作项数',
    `total_count`       INT          NOT NULL COMMENT '计划工作项数',
    `message`           VARCHAR(255) DEFAULT NULL COMMENT '任务进度或安全失败原因',
    `run_id`            BIGINT       DEFAULT NULL COMMENT '失败时关联的单轮 Agent 运行ID',
    `active_key`        VARCHAR(80)  DEFAULT NULL COMMENT '并发分组，终态清空',
    `lease_token`       VARCHAR(36)  DEFAULT NULL COMMENT '执行者的租约令牌',
    `lease_expire_time` DATETIME     DEFAULT NULL COMMENT '租约到期时间',
    `input_json`        MEDIUMTEXT   NOT NULL COMMENT '已授权的业务输入',
    `checkpoint_json`   MEDIUMTEXT                COMMENT '已完成进度的快照',
    `result_json`       MEDIUMTEXT                COMMENT '完整业务结果',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_agent_task_active` (`tenant_id`, `user_id`, `task_type`, `scope_key`, `active_key`),
    KEY `idx_agent_task_owner` (`tenant_id`, `user_id`, `task_type`, `scope_key`, `id`),
    KEY `idx_agent_task_ready` (`status`, `lease_expire_time`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent 后台任务';

-- 新库可能没有旧表。旧版运行中任务没有在途凭据，保留检查点并等待发起人确认后重试。
SET @agent_task_copy_sql = IF(
    EXISTS (SELECT 1 FROM information_schema.tables
            WHERE table_schema = DATABASE() AND table_name = 'ct_template_draft_task'),
    'INSERT INTO ai_agent_task
    (id, tenant_id, user_id, task_type, scope_key, subject_key, title, status, completed_count, total_count,
     message, run_id, active_key, input_json, checkpoint_json, result_json, create_time, update_time, deleted)
SELECT legacy.id, legacy.tenant_id, legacy.user_id, ''contract-template-long-draft'',
       IF(legacy.template_id IS NULL, ''new'', CONCAT(''template:'', legacy.template_id)),
       CAST(legacy.category_id AS CHAR), COALESCE(legacy.template_name, legacy.category_name),
       IF(legacy.status = ''RUNNING'', ''FAILED'', legacy.status), legacy.completed_chapters, legacy.chapter_count,
       IF(legacy.status = ''RUNNING'', ''旧任务最后一步结果无法确认，已保留进度，请手动重试'', legacy.message), legacy.run_id,
       CASE WHEN legacy.status = ''QUEUED''
            THEN IF(legacy.template_id IS NULL, CAST(legacy.category_id AS CHAR), ''template'') END,
       JSON_OBJECT(''categoryId'', legacy.category_id, ''categoryName'', legacy.category_name, ''templateName'', legacy.template_name,
                   ''requirements'', legacy.requirements, ''chapterCount'', legacy.chapter_count),
       legacy.checkpoint_json, legacy.draft_json, legacy.create_time, legacy.update_time, legacy.deleted
FROM ct_template_draft_task legacy
LEFT JOIN ai_agent_task existing ON existing.id = legacy.id AND existing.task_type = ''contract-template-long-draft''
WHERE legacy.deleted = 0 AND existing.id IS NULL',
    'SELECT 1'
);
PREPARE agent_task_copy FROM @agent_task_copy_sql;
EXECUTE agent_task_copy;
DEALLOCATE PREPARE agent_task_copy;
