-- 7A 在目标业务库为全局 Agent 增加创建模板来源。无参数，可重复执行，不修改旧配置或租户授权。
-- 旧记录保留 NULL 及原有工具继承规则。所有节点升级后再使用创建向导。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_config' AND COLUMN_NAME='creation_template'), 'SELECT 1',
    'ALTER TABLE ai_agent_config ADD COLUMN creation_template VARCHAR(50) DEFAULT NULL COMMENT ''创建模板编码，非空时各租户须显式授权工具'' AFTER graph_key');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
