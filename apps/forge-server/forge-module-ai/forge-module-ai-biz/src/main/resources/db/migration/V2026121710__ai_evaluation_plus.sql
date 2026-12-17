-- 5B-1+ 评测增强。无参数，在已安装 5B-1 的当前业务库执行，需要 ALTER 权限。
-- 仅给单侧结果增加可空的 AI 裁判意见和并发占用时间，保留原判定和全部旧记录。可重复执行。
SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_item' AND COLUMN_NAME='judge_json'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_item ADD COLUMN judge_json TEXT DEFAULT NULL COMMENT ''AI 裁判参考分、理由与模型摘要，不参与试点门槛''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;

SET @evaluation_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_evaluation_item' AND COLUMN_NAME='judge_until'), 'SELECT 1',
    'ALTER TABLE ai_evaluation_item ADD COLUMN judge_until DATETIME DEFAULT NULL COMMENT ''单条裁判调用占用截止时间''');
PREPARE evaluation_stmt FROM @evaluation_ddl;
EXECUTE evaluation_stmt;
DEALLOCATE PREPARE evaluation_stmt;
