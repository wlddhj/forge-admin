-- 在当前 MySQL 库为已有 Agent 配置增加有序技能引用。无参数，可重复执行，保留已有绑定。
SET @agent_skills_sql = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_config' AND COLUMN_NAME = 'skill_bindings'
    ),
    'SELECT 1',
    'ALTER TABLE ai_agent_config ADD COLUMN skill_bindings JSON DEFAULT NULL COMMENT ''单Agent有序技能版本引用(JSON数组，空值表示未绑定)'' AFTER model_bindings'
);
PREPARE agent_skills FROM @agent_skills_sql;
EXECUTE agent_skills;
DEALLOCATE PREPARE agent_skills;
