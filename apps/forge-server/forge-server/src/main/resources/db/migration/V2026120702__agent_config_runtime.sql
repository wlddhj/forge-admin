-- 将业务 Agent 运行设置纳入全局配置。先执行 V2026120701，脚本可重复执行。
SET @agent_config_runtime_changes = CONCAT_WS(', ',
    IF(NOT EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'ai_agent_config' AND COLUMN_NAME = 'execution_mode'),
       'ADD COLUMN execution_mode VARCHAR(16) NOT NULL DEFAULT ''LEGACY'' COMMENT ''执行入口(LEGACY:通用 BUSINESS:业务)''', NULL),
    IF(NOT EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'ai_agent_config' AND COLUMN_NAME = 'allowed_sources'),
       'ADD COLUMN allowed_sources JSON DEFAULT NULL COMMENT ''允许的业务入口(JSON数组)''', NULL),
    IF(NOT EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'ai_agent_config' AND COLUMN_NAME = 'tools_per_step'),
       'ADD COLUMN tools_per_step INT DEFAULT NULL COMMENT ''业务模式每轮工具数上限''', NULL),
    IF(NOT EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'ai_agent_config' AND COLUMN_NAME = 'timeout_seconds'),
       'ADD COLUMN timeout_seconds INT DEFAULT NULL COMMENT ''业务模式总时限(秒)''', NULL));
SET @agent_config_runtime_ddl = IF(@agent_config_runtime_changes = '', 'SELECT 1',
    CONCAT('ALTER TABLE ai_agent_config ', @agent_config_runtime_changes));
PREPARE agent_runtime_stmt FROM @agent_config_runtime_ddl;
EXECUTE agent_runtime_stmt;
DEALLOCATE PREPARE agent_runtime_stmt;

-- 已由旧版懒加载创建的流程诊断保留配置 ID、启停、提示词、模型和显式工具约束。
-- 只转换旧模式行，重复执行保留管理员在新版修改的运行设置。
UPDATE ai_agent_config
SET execution_mode = 'BUSINESS',
    allowed_sources = JSON_ARRAY('workflow.diagnosis'),
    allowed_tools = CASE WHEN allowed_tools IS NULL OR JSON_TYPE(allowed_tools) = 'NULL'
        THEN JSON_ARRAY('TERMINAL_DELIVERIES', 'CALLBACK_SUBSCRIPTIONS') ELSE allowed_tools END,
    max_steps = LEAST(2, GREATEST(1, max_steps)),
    tools_per_step = 1,
    timeout_seconds = 15
WHERE agent_code = 'workflow-callback-diagnosis' AND execution_mode = 'LEGACY';

-- 旧版尚未运行过流程诊断时安装一条初始配置。
INSERT INTO ai_agent_config
    (agent_code, agent_name, graph_key, description, system_prompt, model_bindings,
     execution_mode, allowed_sources, allowed_tools, max_steps, tools_per_step, timeout_seconds, status)
SELECT
    'workflow-callback-diagnosis', '流程异常排查', 'conversational-assistant',
    '按当前实例查证终态回调投递与订阅',
    '当前实例已结束。请查明终态 Webhook 与外部业务状态未同步之间的关系。
先查询终态投递。如果已有失败或成功投递，可据此结束。没有投递记录时，继续核对回调订阅。
如果投递记录可能属于较早的终态事件，选择 DELIVERY_NEEDS_VERIFICATION。
每轮只能选择一个工具，每个工具最多调用一次。
最终答案文本仅包含一个 JSON 对象，省略 Markdown 包裹。例如 {"focus":"DELIVERY_FAILED","evidence":["D1"]}。
focus 从 DELIVERY_FAILED、DELIVERY_SUCCEEDED、DELIVERY_NEEDS_VERIFICATION、NO_DELIVERY_RECORD、
NO_MATCHING_SUBSCRIPTION 中选择。evidence 是最多五个工具返回的编号。
没有投递记录时 evidence 为空数组。成功投递表示接收端已响应。',
    JSON_OBJECT('decision', JSON_OBJECT('modelType', 'text'), 'summary', JSON_OBJECT('modelType', 'text')),
    'BUSINESS', JSON_ARRAY('workflow.diagnosis'), JSON_ARRAY('TERMINAL_DELIVERIES', 'CALLBACK_SUBSCRIPTIONS'),
    2, 1, 15, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM ai_agent_config WHERE agent_code = 'workflow-callback-diagnosis'
);
