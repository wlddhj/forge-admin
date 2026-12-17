-- 普通对话添加个人偏好。无参数，在已升级 4A 的当前业务库给 ai_memory 增加可空来源回复主键。
-- 不扫描会话，不回填历史偏好，已有运行来源和召回设置保持不变。可重复执行。
SET @memory_reply_sql = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_memory' AND COLUMN_NAME = 'source_reply_id'
    ),
    'SELECT 1',
    'ALTER TABLE ai_memory ADD COLUMN source_reply_id BIGINT DEFAULT NULL COMMENT ''本人已完成的普通对话回复主键，与来源运行互斥'' AFTER source_run_id'
);
PREPARE memory_reply FROM @memory_reply_sql;
EXECUTE memory_reply;
DEALLOCATE PREPARE memory_reply;
