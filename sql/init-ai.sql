-- ========================================
-- forge-admin AI模块初始化脚本
-- 数据库版本: MySQL 8.0+
-- 创建时间: 2026-06-17
-- 更新时间: 2026-12-17
-- 依赖文件: sql/init.sql
--
-- 与 Flyway 迁移的差异（说明）：
-- 1. 本脚本中的表结构与 com.forge.modules.ai.entity.* 一致（运行时真实期望）
-- 2. Flyway 脚本 V2026061701__ai_module_tables.sql 中的 schema 与 entity 存在
--    字段差异（如 ai_model_config 使用 api_url/entity 使用 api_endpoint），
--    实际生产部署以迁移为准并人工补齐 entity 期望的列；本脚本仅用于全新建库
-- 3. 全新建库直接初始化 AI 分组和用量统计。旧库请执行 upgrade-20261217-ai-menu-groups.sql。
-- ========================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- 平台共享的 SQL 工具表白名单。由平台按需授权表。
CREATE TABLE IF NOT EXISTS `ai_sql_whitelist` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `table_name` varchar(64) NOT NULL COMMENT '表名(小写)',
  `table_comment` varchar(255) DEFAULT NULL COMMENT '表注释(展示给Agent)',
  `enabled` tinyint NOT NULL DEFAULT 1 COMMENT '状态(0:禁用 1:启用)',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` bigint DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_sql_whitelist_table` (`table_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent SQL工具表白名单';


-- ========================================
-- 1. AI模型配置表（与 AiModelConfig entity 一致）
-- ========================================
DROP TABLE IF EXISTS `ai_model_config`;
CREATE TABLE `ai_model_config` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `model_name` varchar(100) NOT NULL COMMENT '模型名称',
  `model_code` varchar(100) NOT NULL COMMENT '模型编码',
  `provider` varchar(50) NOT NULL COMMENT '服务商(deepseek/qwen/glm/openai)',
  `model_type` varchar(20) NOT NULL DEFAULT 'text' COMMENT '模型类型(text/multimodal/image/video/ocr/asr/tts/embedding)',
  `api_endpoint` varchar(255) DEFAULT NULL COMMENT 'API端点',
  `api_key` varchar(255) DEFAULT NULL COMMENT 'API密钥(加密存储)',
  `max_tokens` int DEFAULT 4096 COMMENT '最大Token数',
  `temperature` decimal(3,2) DEFAULT 0.7 COMMENT '温度参数',
  `thinking_disabled` tinyint NOT NULL DEFAULT 0 COMMENT '关闭思考模式(0:默认 1:关闭)',
  `context_window` int DEFAULT 8192 COMMENT '上下文窗口大小',
  `input_price` decimal(10,6) DEFAULT 0 COMMENT '输入价格(元/千Token)',
  `output_price` decimal(10,6) DEFAULT 0 COMMENT '输出价格(元/千Token)',
  `is_default` tinyint DEFAULT 0 COMMENT '是否默认模型(0:否 1:是)',
  `status` tinyint DEFAULT 1 COMMENT '状态(0:禁用 1:启用)',
  `health_status` tinyint NOT NULL DEFAULT 0 COMMENT '健康探测(0:未探测 1:正常 2:异常)',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_code` (`model_code`),
  KEY `idx_provider` (`provider`),
  KEY `idx_model_type` (`model_type`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI模型配置表';

-- ========================================
-- 2. AI对话会话表（与 AiConversation entity 一致）
-- ========================================
DROP TABLE IF EXISTS `ai_chat_conversation`;
CREATE TABLE `ai_chat_conversation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `conversation_id` varchar(64) NOT NULL COMMENT '会话ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `model_id` bigint DEFAULT NULL COMMENT '使用的模型ID',
  `title` varchar(200) DEFAULT NULL COMMENT '会话标题',
  `summary` varchar(500) DEFAULT NULL COMMENT '会话摘要',
  `total_messages` int DEFAULT 0 COMMENT '消息总数',
  `total_tokens` int DEFAULT 0 COMMENT 'Token总数',
  `total_cost` decimal(10,4) DEFAULT 0 COMMENT '总费用(元)',
  `status` tinyint DEFAULT 1 COMMENT '状态(0:已关闭 1:进行中)',
  `last_message_time` datetime DEFAULT NULL COMMENT '最后消息时间',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conversation_id` (`conversation_id`),
  KEY `idx_user_id` (`user_id`),
  KEY `idx_model_id` (`model_id`),
  KEY `idx_status` (`status`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI对话会话表';

-- ========================================
-- 3. AI对话消息表（与 AiMessage entity 一致）
-- ========================================
DROP TABLE IF EXISTS `ai_chat_message`;
CREATE TABLE `ai_chat_message` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `message_id` varchar(64) NOT NULL COMMENT '消息ID',
  `conversation_id` varchar(64) NOT NULL COMMENT '会话ID',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `role` varchar(20) NOT NULL COMMENT '角色(user/assistant/system)',
  `content` text NOT NULL COMMENT '消息内容',
  `reasoning_content` text NULL COMMENT '思考内容(思考模型reasoning_content，仅assistant消息)',
  `input_tokens` int DEFAULT 0 COMMENT '输入Token数',
  `output_tokens` int DEFAULT 0 COMMENT '输出Token数',
  `cost` decimal(10,4) DEFAULT 0 COMMENT '费用(元)',
  `model_id` bigint DEFAULT NULL COMMENT '使用的模型ID',
  `parent_message_id` varchar(64) DEFAULT NULL COMMENT '父消息ID',
  `metadata` json DEFAULT NULL COMMENT '元数据(请求参数等)',
  `status` tinyint DEFAULT 1 COMMENT '状态(0:失败 1:成功)',
  `error_msg` varchar(500) DEFAULT NULL COMMENT '错误信息',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_message_id` (`message_id`),
  KEY `idx_conversation_id` (`conversation_id`),
  KEY `idx_role` (`role`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI对话消息表';

-- ========================================
-- 4. AI文档表（与 AiDocument entity 一致）
-- ========================================
DROP TABLE IF EXISTS `ai_document`;
CREATE TABLE `ai_document` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `attachment_id` bigint DEFAULT NULL COMMENT '附件ID',
  `file_name` varchar(255) NOT NULL COMMENT '文件名称',
  `content` longtext COMMENT '提取的文本内容',
  `summary` text COMMENT 'AI生成的摘要',
  `model_name` varchar(100) DEFAULT NULL COMMENT '使用的模型名称',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '解析状态(0:处理中 1:已完成 2:失败)',
  `error_message` varchar(500) DEFAULT NULL COMMENT '错误信息',
  `model_provider` varchar(50) DEFAULT NULL COMMENT '处理模型提供商',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '删除标记',
  PRIMARY KEY (`id`),
  KEY `idx_user_id` (`user_id`),
  KEY `idx_status` (`status`),
  KEY `idx_create_time` (`create_time`),
  KEY `idx_attachment_id` (`attachment_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI文档表';

-- ========================================
-- 5. AI API用量统计表（与 AiApiUsage entity 一致）
-- 注：该 entity 当前无业务代码引用，保留以便后续接入用量统计功能
-- ========================================
DROP TABLE IF EXISTS `ai_api_usage`;
CREATE TABLE `ai_api_usage` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `model_id` bigint DEFAULT NULL COMMENT '模型ID',
  `usage_date` date NOT NULL COMMENT '使用日期',
  `request_count` int DEFAULT 0 COMMENT '请求次数',
  `success_count` int DEFAULT 0 COMMENT '成功次数',
  `failure_count` int DEFAULT 0 COMMENT '失败次数',
  `total_input_tokens` int DEFAULT 0 COMMENT '总输入Token',
  `total_output_tokens` int DEFAULT 0 COMMENT '总输出Token',
  `total_cost` decimal(10,4) DEFAULT 0 COMMENT '总费用(元)',
  `avg_response_time` int DEFAULT 0 COMMENT '平均响应时间(ms)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_user_model_date` (`tenant_id`, `user_id`, `model_id`, `usage_date`),
  KEY `idx_user_id` (`user_id`),
  KEY `idx_model_id` (`model_id`),
  KEY `idx_usage_date` (`usage_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI API用量统计表';

-- ========================================
-- 6. AI Agent配置表（多步编排，LangGraph4j）
-- ========================================
CREATE TABLE IF NOT EXISTS `ai_agent_config` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `agent_code` varchar(50) NOT NULL COMMENT 'Agent编码',
  `agent_name` varchar(100) NOT NULL COMMENT 'Agent名称',
  `graph_key` varchar(50) NOT NULL COMMENT '编排图标识(代码定义)',
  `creation_template` varchar(50) DEFAULT NULL COMMENT '创建模板编码，非空时各租户须显式授权工具',
  `description` varchar(500) DEFAULT NULL COMMENT '描述',
  `system_prompt` text COMMENT '系统提示词',
  `user_prompt_template` text COMMENT '用户提示词模板',
  `model_bindings` json DEFAULT NULL COMMENT '步骤模型绑定(节点→modelId/modelType)',
  `skill_bindings` json DEFAULT NULL COMMENT '单Agent有序技能版本引用(JSON数组，空值表示未绑定)',
  `execution_mode` varchar(16) NOT NULL DEFAULT 'LEGACY' COMMENT '执行入口(LEGACY:通用 BUSINESS:业务)',
  `allowed_sources` json DEFAULT NULL COMMENT '允许的业务入口(JSON数组)',
  `allowed_tools` json DEFAULT NULL COMMENT '业务工具范围(JSON数组)',
  `tools_per_step` int DEFAULT NULL COMMENT '业务模式每轮工具数上限',
  `timeout_seconds` int DEFAULT NULL COMMENT '业务模式总时限(秒)',
  `max_steps` int NOT NULL DEFAULT 8 COMMENT '最大步数上限',
  `status` tinyint NOT NULL DEFAULT 1 COMMENT '状态(0:禁用 1:启用)',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_code` (`agent_code`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent配置表';

-- ========================================
-- 7. AI Agent运行记录表
-- ========================================
CREATE TABLE IF NOT EXISTS `ai_agent_run` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `pilot_batch_id` bigint DEFAULT NULL COMMENT '实际使用试点配置的评测批次，其他运行为空',
  `retry_of_run_id` bigint DEFAULT NULL COMMENT '主动重试的原对话运行编号，普通运行为空',
  `agent_id` bigint DEFAULT NULL COMMENT 'Agent配置ID(团队运行为NULL)',
  `team_id` bigint DEFAULT NULL COMMENT '团队ID(团队协作运行时)',
  `conversation_id` bigint DEFAULT NULL COMMENT '关联会话ID',
  `user_id` bigint NOT NULL COMMENT '发起用户ID',
  `trigger_type` varchar(20) NOT NULL DEFAULT 'CONVERSATION' COMMENT '触发方式(CONVERSATION/API)',
  `status` varchar(20) NOT NULL DEFAULT 'RUNNING' COMMENT '状态(RUNNING/WAITING_APPROVAL/SUCCEEDED/FAILED/CANCELLED/INVALID_OUTPUT)',
  `last_node` varchar(100) DEFAULT NULL COMMENT '最后执行节点',
  `error_msg` varchar(500) DEFAULT NULL COMMENT '错误信息',
  `failure_code` varchar(32) DEFAULT NULL COMMENT 'Agent 失败分类',
  `execution_profile` text COMMENT '本轮阶段、提示版本和预算快照',
  `input_summary` varchar(500) DEFAULT NULL COMMENT '输入摘要',
  `final_answer` text COMMENT '最终回答',
  `start_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '开始时间',
  `end_time` datetime DEFAULT NULL COMMENT '结束时间',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  UNIQUE KEY `uk_retry_of_run_id` (`retry_of_run_id`),
  KEY idx_run_pilot (tenant_id,pilot_batch_id,agent_id,deleted),
  PRIMARY KEY (`id`),
  KEY `idx_agent_id` (`agent_id`),
  KEY `idx_team_id` (`team_id`),
  KEY `idx_status` (`status`),
  KEY `idx_user_id` (`user_id`),
  KEY `idx_conversation_id` (`conversation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent运行记录表';

-- ========================================
-- 8. AI Agent运行步骤明细表
-- ========================================
CREATE TABLE IF NOT EXISTS `ai_agent_run_step` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `run_id` bigint NOT NULL COMMENT '运行记录ID',
  `seq` int NOT NULL COMMENT '步骤序号',
  `node_name` varchar(100) NOT NULL COMMENT '节点名称',
  `step_type` varchar(20) NOT NULL COMMENT '步骤类型(LLM/TOOL/MULTIMODAL/INTERRUPT)',
  `model_id` bigint DEFAULT NULL COMMENT '使用的模型ID',
  `tool_name` varchar(50) DEFAULT NULL COMMENT '工具名称',
  `step_input` longtext COMMENT '输入内容(JSON)',
  `step_output` longtext COMMENT '输出内容(JSON)',
  `tokens_in` int DEFAULT 0 COMMENT '输入Token数',
  `tokens_out` int DEFAULT 0 COMMENT '输出Token数',
  `duration_ms` int DEFAULT 0 COMMENT '耗时(毫秒)',
  `status` varchar(20) NOT NULL DEFAULT 'SUCCESS' COMMENT '状态(SUCCESS/FAILED/INTERRUPTED)',
  `error` varchar(500) DEFAULT NULL COMMENT '错误信息',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_run_id` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent运行步骤明细表';

-- ========================================
-- 9. AI Agent人工介入待办表
-- ========================================
CREATE TABLE IF NOT EXISTS `ai_agent_todo` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `run_id` bigint NOT NULL COMMENT '运行记录ID',
  `title` varchar(200) NOT NULL COMMENT '待办标题',
  `content` longtext COMMENT '待办内容(待确认操作说明)',
  `status` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT '状态(PENDING/APPROVED/REJECTED)',
  `approver_ids` json DEFAULT NULL COMMENT '业务指定候选审批人',
  `approval_scope` char(64) DEFAULT NULL COMMENT '首次审批的会话、工具和授权版本指纹',
  `handler_id` bigint DEFAULT NULL COMMENT '处理人ID',
  `handler_name` varchar(50) DEFAULT NULL COMMENT '处理人名称',
  `handle_comment` varchar(500) DEFAULT NULL COMMENT '处理意见',
  `handle_time` datetime DEFAULT NULL COMMENT '处理时间',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  PRIMARY KEY (`id`),
  KEY `idx_run_id` (`run_id`),
  KEY `idx_agent_approval_scope` (`tenant_id`, `approval_scope`, `status`, `deleted`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent人工介入待办表';

-- ========================================
-- 业务 Agent 的待审批命令与恢复队列
-- ========================================
CREATE TABLE IF NOT EXISTS ai_agent_operation (
    run_id BIGINT NOT NULL COMMENT '运行ID，也是本地命令幂等键',
    tenant_id BIGINT NOT NULL COMMENT '业务租户',
    agent_code VARCHAR(50) NOT NULL COMMENT '业务定义编码',
    command_version INT NOT NULL COMMENT '冻结命令版本',
    resource_type VARCHAR(80) NOT NULL COMMENT '资源类型',
    resource_id VARCHAR(128) NOT NULL COMMENT '服务端绑定的资源标识',
    source VARCHAR(80) NOT NULL COMMENT '业务来源',
    requester_id BIGINT NOT NULL COMMENT '发起人',
    approver_id BIGINT DEFAULT NULL COMMENT '通过的审批人',
    command_json JSON NOT NULL COMMENT '已批准时原样执行的参数快照',
    status VARCHAR(16) NOT NULL COMMENT 'WAITING/READY/DONE/FAILED/REJECTED',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已失败次数',
    next_attempt DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最早可领取时间',
    PRIMARY KEY (run_id),
    KEY idx_operation_ready (status,next_attempt,run_id),
    CONSTRAINT fk_ai_operation_run FOREIGN KEY (run_id) REFERENCES ai_agent_run(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent审批写操作';

-- Agent 后台任务
CREATE TABLE IF NOT EXISTS `ai_agent_task` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '任务ID',
    `tenant_id`         BIGINT       NOT NULL DEFAULT 1 COMMENT '任务所在租户',
    `user_id`           BIGINT       NOT NULL COMMENT '发起人ID',
    `task_type`         VARCHAR(80)  NOT NULL COMMENT '已注册的任务类型',
    `scope_key`         VARCHAR(80)  NOT NULL COMMENT '业务授权和查询范围',
    `subject_key`       VARCHAR(80)  NOT NULL COMMENT '业务对象键',
    `title`             VARCHAR(100) NOT NULL COMMENT '任务列表标题',
    `status`            VARCHAR(16)  NOT NULL DEFAULT 'QUEUED' COMMENT '状态：QUEUED、RUNNING、SUCCEEDED、FAILED、CANCELLED',
    `completed_count`   INT          NOT NULL DEFAULT 0 COMMENT '已保存的工作项数',
    `total_count`       INT          NOT NULL COMMENT '计划工作项数',
    `message`           VARCHAR(255) DEFAULT NULL COMMENT '任务进度或安全失败原因',
    `run_id`            BIGINT       DEFAULT NULL COMMENT '失败时关联的单轮 Agent 运行ID',
    `active_key`        VARCHAR(80)  DEFAULT NULL COMMENT '并发分组，终态清空',
    `lease_token`       VARCHAR(36)  DEFAULT NULL COMMENT '执行者的租约令牌',
    `lease_expire_time` DATETIME     DEFAULT NULL COMMENT '租约到期时间',
    `deadline_time`     DATETIME     DEFAULT NULL COMMENT '本轮任务硬截止时间',
    `step_deadline_time` DATETIME    DEFAULT NULL COMMENT '当前步骤硬截止时间',
    `input_json`        MEDIUMTEXT   NOT NULL COMMENT '已授权的业务输入',
    `step_in_flight`    TINYINT      DEFAULT 0 COMMENT '已发出步骤未保存结果，NULL 表示旧版未知',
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

-- AI Agent 工具审批恢复队列
CREATE TABLE IF NOT EXISTS ai_agent_approval_resume (
    todo_id BIGINT NOT NULL COMMENT '触发恢复的原审批待办ID',
    run_id BIGINT NOT NULL COMMENT '所属对话或团队运行ID',
    tenant_id BIGINT NOT NULL COMMENT '任务租户ID',
    approved TINYINT NOT NULL COMMENT '审批决定，1 通过，0 驳回',
    legacy_unverified TINYINT NOT NULL DEFAULT 0 COMMENT '旧版工具执行状态无法核验',
    status VARCHAR(16) NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED 待领取，RUNNING 持租约执行',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已领取次数',
    lease_token VARCHAR(36) DEFAULT NULL COMMENT '当前执行者令牌',
    lease_expire_time DATETIME DEFAULT NULL COMMENT '允许其他节点接手的时间',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '入队时间',
    PRIMARY KEY (todo_id),
    KEY idx_approval_resume_ready (status, lease_expire_time, todo_id),
    KEY idx_approval_resume_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent工具审批恢复队列';

-- 10. AI Agent检查点表（LangGraph4j checkpoint 持久化）
-- ========================================
CREATE TABLE IF NOT EXISTS `ai_agent_checkpoint` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `run_id` bigint NOT NULL COMMENT '运行记录ID',
  `thread_id` varchar(64) NOT NULL COMMENT '线程ID',
  `checkpoint_id` varchar(64) NOT NULL COMMENT '检查点ID',
  `parent_id` varchar(64) DEFAULT NULL COMMENT '父检查点ID',
  `node` varchar(100) DEFAULT NULL COMMENT '节点名称',
  `next_node_id` varchar(100) DEFAULT NULL COMMENT '下一节点',
  `state` longtext COMMENT '状态快照(JSON)',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_thread_checkpoint` (`thread_id`, `checkpoint_id`),
  KEY `idx_run_id` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent检查点表';

-- ========================================
-- 初始化菜单数据（与 V2026061703__fix_ai_module_menu.sql 一致）
-- ========================================
-- AI管理目录（顶级目录）
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(300, 'AI管理', 0, '/ai', 'Layout', '/ai/chat', 'MagicStick', 3, 0, NULL, 1, 1, 0, 0),
(380, '智能体与自动化', 300, '/ai/automation', 'Layout', NULL, 'Connection', 3, 0, NULL, 1, 1, 0, 0),
(381, '知识与技能', 300, '/ai/knowledge', 'Layout', NULL, 'FolderOpened', 4, 0, NULL, 1, 1, 0, 0),
(382, '运行监控', 300, '/ai/monitor', 'Layout', NULL, 'DataLine', 5, 0, NULL, 1, 1, 0, 0),
(383, '平台设置', 300, '/ai/settings', 'Layout', NULL, 'Setting', 6, 0, NULL, 1, 1, 0, 0),
(384, '用量统计', 382, '/ai/usage', '/views/ai/usage/index', NULL, 'DataAnalysis', 2, 1, 'ai:usage:query', 1, 1, 0, 1);

-- 智能对话菜单
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(301, '智能对话', 300, '/ai/chat', '/views/ai/chat/index', NULL, 'ChatDotRound', 1, 1, 'ai:chat:list', 1, 1, 0, 0);

-- 智能对话按钮权限
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(302, '对话查询', 301, '', '', NULL, '', 1, 2, 'ai:chat:query',   1, 1, 0, 0),
(303, '发送消息', 301, '', '', NULL, '', 2, 2, 'ai:chat:create',  1, 1, 0, 0),
(304, '删除对话', 301, '', '', NULL, '', 3, 2, 'ai:chat:delete',  1, 1, 0, 0),
(305, '对话编辑', 301, '', '', NULL, '', 5, 2, 'ai:chat:edit',    1, 1, 0, 0);

-- 文档管理菜单
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(310, '文档管理', 381, '/ai/document', '/views/ai/document/index', NULL, 'Document', 1, 1, 'ai:document:list', 1, 1, 0, 0);

-- 文档管理按钮权限
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(311, '文档查询', 310, '', '', NULL, '', 1, 2, 'ai:document:query',   1, 1, 0, 0),
(312, '上传文档', 310, '', '', NULL, '', 2, 2, 'ai:document:upload',  1, 1, 0, 0),
(313, '生成摘要', 310, '', '', NULL, '', 3, 2, 'ai:document:summary', 1, 1, 0, 0),
(314, '删除文档', 310, '', '', NULL, '', 4, 2, 'ai:document:delete',  1, 1, 0, 0);

-- 模型配置菜单
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(320, '模型配置', 383, '/ai/model', '/views/ai/model/index', NULL, 'Setup', 1, 1, 'ai:model:list', 1, 1, 0, 0);

-- 模型配置按钮权限
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(321, '模型查询', 320, '', '', NULL, '', 1, 2, 'ai:model:query',  1, 1, 0, 0),
(322, '配置管理', 320, '', '', NULL, '', 2, 2, 'ai:model:config', 1, 1, 0, 0),
(323, '切换模型', 320, '', '', NULL, '', 3, 2, 'ai:model:switch', 1, 1, 0, 0),
(324, '模型新增', 320, '', '', NULL, '', 4, 2, 'ai:model:add',    1, 1, 0, 0),
(325, '模型删除', 320, '', '', NULL, '', 5, 2, 'ai:model:delete', 1, 1, 0, 0);

-- ========================================
-- 角色菜单关联（超级管理员拥有所有AI菜单）
-- ========================================
INSERT INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
-- AI 主菜单、分组和用量统计
(1, 300), (1, 380), (1, 381), (1, 382), (1, 383), (1, 384),
-- 智能对话
(1, 301), (1, 302), (1, 303), (1, 304), (1, 305),
-- 文档管理
(1, 310), (1, 311), (1, 312), (1, 313), (1, 314),
-- 模型配置
(1, 320), (1, 321), (1, 322), (1, 323), (1, 324), (1, 325);

-- Agent 编排（页面 331/334/336 + 按钮 332/333/335/337/338/339）
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(331, '智能体管理', 380, '/ai/agent/config', '/views/ai/agent/config/index', NULL, 'Monitor', 1, 1, 'ai:agent:list', 1, 1, 0, 0),
(332, 'Agent查询',  331, '', '', NULL, '', 1, 2, 'ai:agent:query',  1, 1, 0, 0),
(333, 'Agent配置',  331, '', '', NULL, '', 2, 2, 'ai:agent:config', 1, 1, 0, 0),
(334, '运行历史', 382, '/ai/agent/run', '/views/ai/agent/run/index', NULL, 'DataLine', 1, 1, 'ai:agent:list', 1, 1, 0, 0),
(335, '运行查询',  334, '', '', NULL, '', 1, 2, 'ai:agent:query', 1, 1, 0, 0),
(336, '人工待办', 300, '/ai/agent/todo', '/views/ai/agent/todo/index', NULL, 'Checked', 2, 1, 'ai:agent:list', 1, 1, 0, 0),
(337, '待办审批',  336, '', '', NULL, '', 1, 2, 'ai:agent:approve', 1, 1, 0, 0),
(338, '待办驳回',  336, '', '', NULL, '', 2, 2, 'ai:agent:reject',  1, 1, 0, 0),
(339, 'Agent对话', 301, '', '', NULL, '', 4, 2, 'ai:agent:run',  1, 1, 0, 0);

INSERT INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
(1, 331), (1, 332), (1, 333), (1, 334), (1, 335), (1, 336), (1, 337), (1, 338), (1, 339);

-- ========================================
-- 初始化内置 Agent 配置（编排图代码定义）
-- ========================================
INSERT INTO `ai_agent_config` (`agent_code`, `agent_name`, `graph_key`, `description`, `system_prompt`, `user_prompt_template`, `model_bindings`, `max_steps`, `status`, `remark`) VALUES
('conversational-assistant', '智能对话助手(Agent)', 'conversational-assistant',
 '多步编排对话Agent：图片理解 → 工具决策循环 → 高危确认 → 总结回答',
 '你是一个严谨的助手。判断是否需要工具：仅当问题需要查询数据库或抓取白名单网页等外部信息时才调用工具；自我介绍、常识问答等无需外部信息的问题，必须直接输出 final 回答。基于工具结果如实回答，不要编造。',
 '请处理用户请求：{input}',
 JSON_OBJECT('decision', JSON_OBJECT('modelType', 'text'), 'multimodal', JSON_OBJECT('modelType', 'multimodal'), 'summary', JSON_OBJECT('modelType', 'text')),
 8, 1, '内置默认Agent，图结构代码定义');

-- 业务 Agent 由已安装模块的 AgentDefinition 在启动时登记。

-- ========================================
-- 运行及待办页面共用系统字典，按类型和值补缺以保留现有展示配置。
INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('Agent运行状态', 'ai_agent_run_status', 1, 1), ('Agent待办状态', 'ai_agent_todo_status', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_agent_run_status' kind, '运行中' label, 'RUNNING' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_agent_run_status', '待确认', 'WAITING_APPROVAL', 2, 'warning'
    UNION ALL SELECT 'ai_agent_run_status', '成功', 'SUCCEEDED', 3, 'success'
    UNION ALL SELECT 'ai_agent_run_status', '失败', 'FAILED', 4, 'danger'
    UNION ALL SELECT 'ai_agent_run_status', '结果格式无效', 'INVALID_OUTPUT', 5, 'danger'
    UNION ALL SELECT 'ai_agent_run_status', '已取消', 'CANCELLED', 6, 'info'
    UNION ALL SELECT 'ai_agent_todo_status', '待处理', 'PENDING', 1, 'warning'
    UNION ALL SELECT 'ai_agent_todo_status', '已通过', 'APPROVED', 2, 'success'
    UNION ALL SELECT 'ai_agent_todo_status', '已驳回', 'REJECTED', 3, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data existing
    WHERE existing.dict_type = d.kind AND existing.dict_value = d.val AND existing.deleted = 0
);

-- ========================================
-- AI 模型类型字典
-- ========================================
INSERT INTO `sys_dict_type` (`dict_name`, `dict_type`, `status`, `is_system`, `remark`) VALUES
('AI模型类型', 'ai_model_type', 1, 1, 'AI模型能力类型');
INSERT INTO `sys_dict_data` (`dict_type`, `dict_label`, `dict_value`, `dict_sort`, `list_class`, `status`) VALUES
('ai_model_type', '文本生成',   'text',       1, 'primary', 1),
('ai_model_type', '多模态理解', 'multimodal', 2, 'success', 1),
('ai_model_type', '图像生成',   'image',      3, 'warning', 1),
('ai_model_type', '视频生成',   'video',      4, 'danger',  1),
('ai_model_type', 'OCR',        'ocr',        5, 'info',    1),
('ai_model_type', '语音识别',   'asr',        6, 'primary', 1),
('ai_model_type', '语音合成',   'tts',        7, 'success', 1),
('ai_model_type', '向量检索',   'embedding',  8, 'info',    1);

-- ========================================
-- 初始化模型配置数据
-- ========================================
INSERT INTO `ai_model_config` (`id`, `model_name`, `model_code`, `provider`, `api_endpoint`, `max_tokens`, `temperature`, `context_window`, `input_price`, `output_price`, `is_default`, `status`, `remark`) VALUES
(1, 'DeepSeek Chat',  'deepseek-chat',  'deepseek', 'https://api.deepseek.com/v1',                          4096, 0.7,  64000, 0.001,   0.002, 1, 1, 'DeepSeek通用对话模型(默认)'),
(2, 'DeepSeek Coder', 'deepseek-coder', 'deepseek', 'https://api.deepseek.com/v1',                          4096, 0.5,  16000, 0.001,   0.002, 0, 1, 'DeepSeek代码专用模型'),
(3, '通义千问 Turbo', 'qwen-turbo',     'qwen',     'https://dashscope.aliyuncs.com/compatible-mode/v1',    4096, 0.7,   8192, 0.002,   0.006, 0, 1, '阿里通义千问快速版'),
(4, '通义千问 Plus',  'qwen-plus',      'qwen',     'https://dashscope.aliyuncs.com/compatible-mode/v1',    4096, 0.7,  32768, 0.004,   0.012, 0, 1, '阿里通义千问增强版'),
(5, '智谱 GLM-4-Flash','glm-4-flash',  'glm',      'https://open.bigmodel.cn/api/paas/v4',                  4096, 0.7, 128000, 0.0001,  0.0001,0, 1, '智谱AI GLM-4极速版'),
(6, '文心一言 ERNIE-4.0','ernie-4.0-8k','ernie',   'https://qianfan.baidubce.com/v2',                       4096, 0.7,   8000, 0.012,   0.012, 0, 2, '百度千帆v2(OpenAI兼容)，需配置API Key后启用');
-- ========================================
-- 11. AI Agent定时任务表（后台自动化）
-- ========================================
CREATE TABLE IF NOT EXISTS `ai_agent_job` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `job_name` varchar(100) NOT NULL COMMENT '任务名称',
  `agent_code` varchar(50) DEFAULT NULL COMMENT 'Agent编码(与team_code二选一)',
  `team_code` varchar(50) DEFAULT NULL COMMENT '团队编码(与agent_code二选一，配了走团队协作图)',
  `sys_job_id` bigint DEFAULT NULL COMMENT '关联sys_job ID',
  `input_template` text COMMENT '输入模板(支持{date}/{yesterday}/{datetime}占位符)',
  `cron_expression` varchar(100) NOT NULL COMMENT 'cron表达式',
  `status` tinyint NOT NULL DEFAULT 1 COMMENT '状态(0:停止 1:启用)',
  `last_run_id` bigint DEFAULT NULL COMMENT '最近运行记录ID',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  PRIMARY KEY (`id`),
  KEY `idx_agent_code` (`agent_code`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent定时任务表';

-- ========================================
-- 12. AI Agent团队表（Supervisor 调度式多 Agent 协作）
-- ========================================
CREATE TABLE IF NOT EXISTS `ai_agent_team` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `team_code` varchar(50) NOT NULL COMMENT '团队编码',
  `team_name` varchar(100) NOT NULL COMMENT '团队名称',
  `description` varchar(500) DEFAULT NULL COMMENT '团队描述',
  `supervisor_prompt` text NOT NULL COMMENT 'Supervisor 系统提示词(含路由规则)',
  `model_bindings` json DEFAULT NULL COMMENT '模型绑定({"supervisor":{modelId|modelType},"summary":{...}})',
  `max_rounds` int NOT NULL DEFAULT 6 COMMENT 'Supervisor 最大调度轮次',
  `status` tinyint NOT NULL DEFAULT 1 COMMENT '状态(0:停止 1:启用)',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_team_code` (`tenant_id`, `team_code`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent团队表';

CREATE TABLE IF NOT EXISTS `ai_agent_team_member` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `team_id` bigint NOT NULL COMMENT '团队ID',
  `agent_id` bigint NOT NULL COMMENT 'Agent配置ID(ai_agent_config.id)',
  `member_role` varchar(200) NOT NULL COMMENT '成员职责描述(注入Supervisor路由提示词)',
  `allowed_tools` json DEFAULT NULL COMMENT '工具白名单(JSON数组,空=继承全部)',
  `max_steps` int DEFAULT NULL COMMENT '专家内最大循环步数(NULL=取Agent配置)',
  `sort_order` int NOT NULL DEFAULT 0 COMMENT '排序',
  `tenant_id` bigint NOT NULL DEFAULT 1 COMMENT '租户ID',
  `create_by` bigint DEFAULT NULL COMMENT '创建者',
  `update_by` varchar(50) DEFAULT NULL COMMENT '更新者',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint DEFAULT 0 COMMENT '删除标记',
  PRIMARY KEY (`id`),
  KEY `idx_team_id` (`team_id`),
  KEY `idx_agent_id` (`agent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Agent团队成员表';

-- SQL 白名单菜单使用 340-344，Agent 任务使用 346-349，与增量安装口径一致。
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(340, 'SQL 白名单', 383, '/ai/sql-whitelist', '/views/ai/sql-whitelist/index', NULL, 'Lock', 2, 1, 'ai:sql-whitelist:list', 1, 1, 0, 0),
(341, '白名单查询', 340, '', '', NULL, '', 1, 2, 'ai:sql-whitelist:query', 1, 1, 0, 0),
(342, '白名单新增', 340, '', '', NULL, '', 2, 2, 'ai:sql-whitelist:add', 1, 1, 0, 0),
(343, '白名单编辑', 340, '', '', NULL, '', 3, 2, 'ai:sql-whitelist:edit', 1, 1, 0, 0),
(344, '白名单删除', 340, '', '', NULL, '', 4, 2, 'ai:sql-whitelist:remove', 1, 1, 0, 0);

INSERT INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
(1, 340), (1, 341), (1, 342), (1, 343), (1, 344);

-- Agent 任务菜单（挂 AI 管理 300）
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(346, '定时任务', 380, '/ai/agent/job', '/views/ai/agent/job/index', NULL, 'AlarmClock', 3, 1, 'ai:agent:job:list', 1, 1, 0, 0),
(347, '任务查询', 346, '', '', NULL, '', 1, 2, 'ai:agent:query',    1, 1, 0, 0),
(348, '任务配置', 346, '', '', NULL, '', 2, 2, 'ai:agent:job:config', 1, 1, 0, 0),
(349, '立即执行', 346, '', '', NULL, '', 3, 2, 'ai:agent:job:run',   1, 1, 0, 0);

INSERT INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
(1, 346), (1, 347), (1, 348), (1, 349);

-- Agent 团队菜单（挂 AI 管理 300，页面 2551 + 按钮 2552-2555）
INSERT INTO `sys_menu` (`id`, `menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`, `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`) VALUES
(2551, '智能体团队', 380, '/ai/agent-team', '/views/ai/agent-team/index', NULL, 'User', 2, 1, 'ai:team:query',  1, 1, 0, 0),
(2552, '团队查询', 2551, '', '', NULL, '', 1, 2, 'ai:team:query',  1, 1, 0, 0),
(2553, '团队新增', 2551, '', '', NULL, '', 2, 2, 'ai:team:add',    1, 1, 0, 0),
(2554, '团队编辑', 2551, '', '', NULL, '', 3, 2, 'ai:team:edit',   1, 1, 0, 0),
(2555, '团队删除', 2551, '', '', NULL, '', 4, 2, 'ai:team:remove', 1, 1, 0, 0);

INSERT INTO `sys_role_menu` (`role_id`, `menu_id`) VALUES
(1, 2551), (1, 2552), (1, 2553), (1, 2554), (1, 2555);

-- 平台技能中心。向当前库添加全局技能、版本、操作记录、权限和字典，无参数，可重复执行。
-- 已有库需先完成 1A 的 ai_agent_config.skill_bindings 与 ai_agent_run.execution_profile 升级。
CREATE TABLE IF NOT EXISTS ai_skill (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '全局唯一的技能编码',
    skill_name varchar(80) NOT NULL COMMENT '技能名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions text NOT NULL COMMENT '仅作为文本使用的工作方法',
    content_hash char(64) NOT NULL COMMENT '编码、名称、场景与正文的审核指纹',
    revision int NOT NULL COMMENT '每次保存和流转递增的修订号',
    state varchar(16) NOT NULL COMMENT '工作稿状态，字典 ai_skill_state',
    author_id bigint NOT NULL COMMENT '当前工作稿作者，禁止自审',
    submitter_id bigint DEFAULT NULL COMMENT '本次送审人，禁止自审',
    reviewer_id bigint DEFAULT NULL COMMENT '本次审核人',
    latest_version int NOT NULL COMMENT '最近一次发布序号，未发布为零',
    trial_report text DEFAULT NULL COMMENT '本次修订的固定样例对照试跑结果 JSON',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_code (skill_code, deleted),
    KEY idx_skill_state (state, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能及当前工作稿';

CREATE TABLE IF NOT EXISTS ai_skill_version (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '全局唯一的技能编码',
    skill_name varchar(80) NOT NULL COMMENT '技能名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions text NOT NULL COMMENT '仅作为文本使用的工作方法',
    content_hash char(64) NOT NULL COMMENT '编码、名称、场景与正文的审核指纹',
    skill_ref varchar(64) NOT NULL COMMENT '固定引用，格式为编码@版本号',
    version_no int NOT NULL COMMENT '该编码下的发布序号',
    state varchar(16) NOT NULL COMMENT '可用、停用或撤回，字典 ai_skill_state',
    author_id bigint NOT NULL COMMENT '发布内容的作者',
    reviewer_id bigint NOT NULL COMMENT '确认该指纹的审核人',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_ref (skill_ref, deleted),
    UNIQUE KEY uk_skill_code_version (skill_code, version_no, deleted),
    KEY idx_skill_version_state (state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能的不可变发布版本';

CREATE TABLE IF NOT EXISTS ai_skill_audit (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '平台技能编码',
    revision int NOT NULL COMMENT '操作后的工作稿修订号',
    action_code varchar(20) NOT NULL COMMENT '操作类型，字典 ai_skill_action',
    skill_ref varchar(64) DEFAULT NULL COMMENT '涉及的固定版本',
    content_hash char(64) NOT NULL COMMENT '本次操作对应的审核指纹',
    comment_text varchar(500) DEFAULT NULL COMMENT '审核意见、停用原因或试跑摘要',
    trial_report text DEFAULT NULL COMMENT '仅试跑时记录对照结果 JSON',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    KEY idx_skill_audit (skill_code, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能操作及审核记录';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('技能状态', 'ai_skill_state', 1, 1), ('技能操作', 'ai_skill_action', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_skill_state' kind, '草稿' label, 'DRAFT' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_skill_state', '待审核', 'REVIEW', 2, 'warning'
    UNION ALL SELECT 'ai_skill_state', '已退回', 'RETURNED', 3, 'danger'
    UNION ALL SELECT 'ai_skill_state', '待发布', 'APPROVED', 4, 'primary'
    UNION ALL SELECT 'ai_skill_state', '已发布', 'PUBLISHED', 5, 'success'
    UNION ALL SELECT 'ai_skill_state', '可绑定', 'ACTIVE', 6, 'success'
    UNION ALL SELECT 'ai_skill_state', '已停用', 'DISABLED', 7, 'warning'
    UNION ALL SELECT 'ai_skill_state', '已撤回', 'WITHDRAWN', 8, 'danger'
    UNION ALL SELECT 'ai_skill_action', '保存草稿', 'EDIT', 1, 'info'
    UNION ALL SELECT 'ai_skill_action', '对照试跑', 'TRIAL', 2, 'info'
    UNION ALL SELECT 'ai_skill_action', '送审', 'SUBMIT', 3, 'info'
    UNION ALL SELECT 'ai_skill_action', '审核通过', 'APPROVE', 4, 'info'
    UNION ALL SELECT 'ai_skill_action', '退回', 'RETURN', 5, 'info'
    UNION ALL SELECT 'ai_skill_action', '发布版本', 'PUBLISH', 6, 'info'
    UNION ALL SELECT 'ai_skill_action', '停用版本', 'DISABLE', 7, 'info'
    UNION ALL SELECT 'ai_skill_action', '紧急撤回', 'WITHDRAW', 8, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(350, '平台技能', 381, '/ai/skill', '/views/ai/skill/index', 'Collection', 3, 1, 'ai:skill:query', 1, 1, 0, 0),
(351, '技能编辑', 350, '', '', '', 1, 2, 'ai:skill:edit', 1, 1, 0, 0),
(352, '技能试跑', 350, '', '', '', 2, 2, 'ai:skill:trial', 1, 1, 0, 0),
(353, '技能审核', 350, '', '', '', 3, 2, 'ai:skill:review', 1, 1, 0, 0),
(354, '技能发布与停用', 350, '', '', '', 4, 2, 'ai:skill:publish', 1, 1, 0, 0),
(355, '技能紧急撤回', 350, '', '', '', 5, 2, 'ai:skill:withdraw', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE id BETWEEN 350 AND 355 AND permission LIKE 'ai:skill:%' AND deleted = 0;

SET FOREIGN_KEY_CHECKS = 1;

-- 完成
-- 1C 租户私有技能、授权和团队绑定。无参数，需先应用 1B 技能中心升级。
-- 在当前库创建五张表及角色 1 的菜单权限。可重复执行，不自动授予或绑定任何版本。
CREATE TABLE IF NOT EXISTS ai_tenant_skill (
    tenant_id bigint NOT NULL COMMENT '所属租户',
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '租户内唯一的技能编码',
    skill_name varchar(80) NOT NULL COMMENT '技能名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions text NOT NULL COMMENT '仅作为文本使用的工作方法',
    content_hash char(64) NOT NULL COMMENT '编码、名称、场景与正文的审核指纹',
    revision int NOT NULL COMMENT '每次保存和流转递增的修订号',
    state varchar(16) NOT NULL COMMENT '工作稿状态，字典 ai_skill_state',
    author_id bigint NOT NULL COMMENT '当前工作稿作者，禁止自审',
    submitter_id bigint DEFAULT NULL COMMENT '本次送审人，禁止自审',
    reviewer_id bigint DEFAULT NULL COMMENT '本次审核人',
    latest_version int NOT NULL COMMENT '最近一次发布序号，未发布为零',
    trial_report text DEFAULT NULL COMMENT '本次修订的固定样例对照试跑结果 JSON',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_code (tenant_id, skill_code, deleted),
    KEY idx_skill_state (tenant_id, state, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户私有技能及当前工作稿';

CREATE TABLE IF NOT EXISTS ai_tenant_skill_version (
    tenant_id bigint NOT NULL COMMENT '所属租户',
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '租户内唯一的技能编码',
    skill_name varchar(80) NOT NULL COMMENT '技能名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions text NOT NULL COMMENT '仅作为文本使用的工作方法',
    content_hash char(64) NOT NULL COMMENT '编码、名称、场景与正文的审核指纹',
    skill_ref varchar(64) NOT NULL COMMENT '固定引用，格式为编码@版本号',
    version_no int NOT NULL COMMENT '该编码下的发布序号',
    state varchar(16) NOT NULL COMMENT '可用、停用或撤回，字典 ai_skill_state',
    author_id bigint NOT NULL COMMENT '发布内容的作者',
    reviewer_id bigint NOT NULL COMMENT '确认该指纹的审核人',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_ref (tenant_id, skill_ref, deleted),
    UNIQUE KEY uk_skill_code_version (tenant_id, skill_code, version_no, deleted),
    KEY idx_skill_version_state (tenant_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户私有技能的不可变发布版本';

CREATE TABLE IF NOT EXISTS ai_tenant_skill_audit (
    tenant_id bigint NOT NULL COMMENT '所属租户',
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_code varchar(48) NOT NULL COMMENT '租户私有技能编码',
    revision int NOT NULL COMMENT '操作后的工作稿修订号',
    action_code varchar(20) NOT NULL COMMENT '操作类型，字典 ai_skill_action',
    skill_ref varchar(64) DEFAULT NULL COMMENT '涉及的固定版本',
    content_hash char(64) NOT NULL COMMENT '本次操作对应的审核指纹',
    comment_text varchar(500) DEFAULT NULL COMMENT '审核意见、停用原因或试跑摘要',
    trial_report text DEFAULT NULL COMMENT '仅试跑时记录对照结果 JSON',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，删除时为本行主键',
    PRIMARY KEY (id),
    KEY idx_skill_audit (tenant_id, skill_code, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户私有技能操作及审核记录';

CREATE TABLE IF NOT EXISTS ai_skill_grant (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '授权记录编号',
    tenant_id bigint NOT NULL COMMENT '被授权租户',
    skill_ref varchar(64) NOT NULL COMMENT '平台固定版本引用',
    granted tinyint NOT NULL COMMENT '是否有效，撤销保留记录',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '删除标记',
    PRIMARY KEY (id),
    KEY idx_tenant_grant (tenant_id, skill_ref, granted),
    KEY idx_version_grant (skill_ref, granted, tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台技能版本的租户授权记录';

CREATE TABLE IF NOT EXISTS ai_tenant_skill_binding (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '绑定记录编号',
    tenant_id bigint NOT NULL COMMENT '所属租户',
    team_id bigint NOT NULL DEFAULT 0 COMMENT '团队编号，独立 Agent 为零',
    agent_id bigint NOT NULL DEFAULT 0 COMMENT 'Agent 编号，团队主管为零',
    bindings text DEFAULT NULL COMMENT '有序技能引用 JSON，独立 Agent 空值表示继承，空数组表示不使用',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_target (tenant_id, team_id, agent_id),
    KEY idx_agent_binding (agent_id, tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户独立 Agent 和团队角色的技能绑定';

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(356, '平台技能分发', 350, '', '', '', 6, 2, 'ai:skill:grant', 1, 1, 0, 0),
(357, '租户技能', 381, '/ai/tenant-skill', '/views/ai/tenant-skill/index', 'Notebook', 2, 1, 'ai:tenant-skill:query', 1, 1, 0, 0),
(358, '私有技能编辑', 357, '', '', '', 1, 2, 'ai:tenant-skill:edit', 1, 1, 0, 0),
(359, '私有技能试跑', 357, '', '', '', 2, 2, 'ai:tenant-skill:trial', 1, 1, 0, 0),
(360, '私有技能审核', 357, '', '', '', 3, 2, 'ai:tenant-skill:review', 1, 1, 0, 0),
(361, '私有技能发布与停用', 357, '', '', '', 4, 2, 'ai:tenant-skill:publish', 1, 1, 0, 0),
(362, '私有技能紧急撤回', 357, '', '', '', 5, 2, 'ai:tenant-skill:withdraw', 1, 1, 0, 0),
(363, '租户技能绑定', 357, '', '', '', 6, 2, 'ai:tenant-skill:bind', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE id BETWEEN 356 AND 363 AND deleted = 0
    AND (permission = 'ai:skill:grant' OR permission LIKE 'ai:tenant-skill:%');

SELECT 'AI模块初始化完成!' AS message;

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(364, 'Agent 只读试跑', 331, '', '', '', 3, 2, 'ai:agent:trial', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE id = 364 AND parent_id = 331 AND deleted = 0 AND permission = 'ai:agent:trial';

-- 2B 知识与工具。无参数，完成 2A 后在当前库执行。新增授权表、风险字典及角色 1 的两个按钮，不扫描或授权已有文档。
CREATE TABLE IF NOT EXISTS ai_agent_access (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id bigint NOT NULL COMMENT '租户编号',
    agent_id bigint NOT NULL COMMENT '全局 Agent 编号，团队专家沿用其对应编号',
    user_id bigint NOT NULL COMMENT '0 为租户工具策略，正数为本人知识库',
    grants_json json NOT NULL COMMENT '工具编码数组或本人文档编号数组，空数组显式禁止',
    approval_json json DEFAULT NULL COMMENT '工具审批策略，空值沿用平台默认',
    revision int NOT NULL DEFAULT 1 COMMENT '乐观锁版本，未配置为 0',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，撤权更新原行',
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_access (tenant_id, agent_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 租户工具白名单与用户知识库';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('Agent 工具风险', 'ai_tool_risk', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_tool_risk', d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT '只读' label, 'READ' val, 1 seq, 'success' style
    UNION ALL SELECT '受限读取', 'RESTRICTED', 2, 'warning'
    UNION ALL SELECT '高风险', 'HIGH', 3, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = 'ai_tool_risk' AND e.dict_value = d.val AND e.deleted = 0
);

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('Agent 工具审批策略', 'ai_tool_approval', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_tool_approval', d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT '免审批' label, 'NONE' val, 1 seq, 'success' style
    UNION ALL SELECT '首次审批', 'FIRST', 2, 'primary'
    UNION ALL SELECT '每次审批', 'ALWAYS', 3, 'warning'
    UNION ALL SELECT '强制审批', 'REQUIRED', 4, 'danger'
    UNION ALL SELECT '禁止调用', 'DENY', 5, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = 'ai_tool_approval' AND e.dict_value = d.val AND e.deleted = 0
);

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(365, '租户工具授权', 331, '', '', '', 4, 2, 'ai:agent:tools', 1, 1, 0, 0),
(366, '绑定个人知识库', 331, '', '', '', 5, 2, 'ai:agent:knowledge', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE parent_id = 331 AND deleted = 0 AND
    ((id = 365 AND permission = 'ai:agent:tools') OR (id = 366 AND permission = 'ai:agent:knowledge'));

-- 3A BOT 试点。无参数，在当前库创建岗位与执行流水、字典和角色 1 菜单。不会创建实例、启动巡检或投递消息。
CREATE TABLE IF NOT EXISTS ai_bot (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id bigint NOT NULL COMMENT '业务租户编号',
    owner_id bigint NOT NULL COMMENT '负责人兼执行用户，取当前登录人',
    template_code varchar(50) NOT NULL COMMENT '岗位模板编码，对应受控业务 Agent',
    bot_name varchar(80) NOT NULL COMMENT '本人设置的岗位名称',
    state varchar(16) NOT NULL DEFAULT 'PAUSED' COMMENT '调度状态，PAUSED 暂停，ACTIVE 启用',
    first_time char(5) NOT NULL COMMENT '启用后的首次运行时刻，上海时间 HH:mm',
    interval_hours int NOT NULL COMMENT '首次运行后每隔 1 到 24 小时执行',
    quiet_start char(5) DEFAULT NULL COMMENT '定时静默起点 HH:mm，含起点，空表示关闭',
    quiet_end char(5) DEFAULT NULL COMMENT '定时静默终点 HH:mm，不含终点，支持跨日',
    daily_limit int NOT NULL COMMENT '每日 Agent 启动上限，手动、周期和重试共用',
    next_fire_time datetime DEFAULT NULL COMMENT '下一周期窗口，暂停时为空',
    revision int NOT NULL DEFAULT 1 COMMENT '配置和开关的并发版本，从 1 开始',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_owner (tenant_id, owner_id, id),
    KEY idx_due (state, deleted, next_fire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 租户岗位实例';

CREATE TABLE IF NOT EXISTS ai_bot_execution (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id bigint NOT NULL COMMENT '业务租户编号',
    bot_id bigint NOT NULL COMMENT '所属岗位实例',
    owner_id bigint NOT NULL COMMENT '本次执行身份，手动操作时也是触发人',
    window_time datetime NOT NULL COMMENT '按上海时间分钟去重，重试沿用原触发窗口',
    attempt_no int NOT NULL COMMENT '同一窗口从 1 开始，失败后显式重试递增',
    trigger_type varchar(16) NOT NULL COMMENT '触发方式 MANUAL、SCHEDULE 或 RETRY',
    revision int NOT NULL COMMENT '触发时的岗位配置版本',
    state varchar(16) NOT NULL COMMENT '排队、执行中、成功、失败、取消或跳过',
    budget_day date NOT NULL COMMENT '额度归属日，按上海时间计算',
    budget_state varchar(16) NOT NULL COMMENT '本次额度状态 RESERVED 预留、USED 已用、RELEASED 已释放',
    daily_limit int NOT NULL COMMENT '触发时每日额度上限',
    run_id bigint DEFAULT NULL COMMENT 'Agent 运行编号，启动前为空',
    deadline_time datetime NOT NULL COMMENT '队列或执行截止时间，过期禁止自动重放',
    finish_time datetime DEFAULT NULL COMMENT '进入终态的时间',
    message varchar(200) DEFAULT NULL COMMENT '可公开的完成或失败说明，禁止写入原始异常',
    draft text COMMENT '仅成功后生成的本人汇报草稿，禁止自动发送',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_owner (tenant_id, owner_id, id),
    UNIQUE KEY uk_window (tenant_id, bot_id, window_time, attempt_no),
    KEY idx_budget (tenant_id, bot_id, budget_day, budget_state),
    KEY idx_history (tenant_id, bot_id, id),
    KEY idx_dispatch (state, deleted, deadline_time),
    KEY idx_run (tenant_id, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 触发记录及逐次预算流水';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('BOT 调度状态', 'ai_bot_state', 1, 1),
('BOT 触发方式', 'ai_bot_trigger', 1, 1),
('BOT 执行状态', 'ai_bot_execution_state', 1, 1),
('BOT 额度状态', 'ai_bot_budget_state', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_bot_state' kind, '暂停' title, 'PAUSED' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_bot_state' kind, '已启用' title, 'ACTIVE' val, 2 seq, 'success' style
    UNION ALL SELECT 'ai_bot_trigger' kind, '手动试跑' title, 'MANUAL' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_bot_trigger' kind, '周期巡检' title, 'SCHEDULE' val, 2 seq, 'info' style
    UNION ALL SELECT 'ai_bot_trigger' kind, '失败重试' title, 'RETRY' val, 3 seq, 'warning' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '排队中' title, 'QUEUED' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '执行中' title, 'RUNNING' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '已生成' title, 'SUCCEEDED' val, 3 seq, 'success' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '失败' title, 'FAILED' val, 4 seq, 'danger' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '已取消' title, 'CANCELLED' val, 5 seq, 'info' style
    UNION ALL SELECT 'ai_bot_execution_state' kind, '已跳过' title, 'SKIPPED' val, 6 seq, 'warning' style
    UNION ALL SELECT 'ai_bot_budget_state' kind, '已预留' title, 'RESERVED' val, 1 seq, 'warning' style
    UNION ALL SELECT 'ai_bot_budget_state' kind, '已使用' title, 'USED' val, 2 seq, 'primary' style
    UNION ALL SELECT 'ai_bot_budget_state' kind, '未占用' title, 'RELEASED' val, 3 seq, 'info' style
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(367, 'BOT 巡检', 380, '/ai/bot', '/views/ai/bot/index', 'AlarmClock', 4, 1, 'ai:bot:query', 1, 1, 0, 0),
(368, '维护岗位', 367, '', '', '', 1, 2, 'ai:bot:edit', 1, 1, 0, 0),
(369, '试跑与重试', 367, '', '', '', 2, 2, 'ai:bot:run', 1, 1, 0, 0),
(370, '启停巡检', 367, '', '', '', 3, 2, 'ai:bot:toggle', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE deleted = 0 AND id BETWEEN 367 AND 370 AND permission LIKE 'ai:bot:%';

-- 3A+ 统一调度。通用任务执行流水与展示字典。
CREATE TABLE IF NOT EXISTS ai_agent_job_execution (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '执行编号',
    tenant_id bigint NOT NULL COMMENT '业务租户编号',
    job_id bigint NOT NULL COMMENT '原 AI 定时任务编号',
    requester_id bigint NOT NULL COMMENT '手动触发用户，Quartz 为 0，不用于模型执行身份',
    window_time datetime NOT NULL COMMENT '上海时间触发窗口，精确到秒，重试沿用原窗口',
    attempt_no int NOT NULL COMMENT '窗口内从 1 开始的尝试序号',
    trigger_type varchar(16) NOT NULL COMMENT '触发类型 MANUAL、SCHEDULE、RETRY',
    state varchar(24) NOT NULL COMMENT '排队、运行、成功、失败、取消、跳过或移交审批',
    run_id bigint DEFAULT NULL COMMENT 'Agent 运行编号，启动前为空',
    deadline_time datetime NOT NULL COMMENT '排队或运行截止，超时禁止自动重放',
    finish_time datetime DEFAULT NULL COMMENT '调度尝试结束时间',
    message varchar(200) DEFAULT NULL COMMENT '状态说明，不含输入模板或模型输出',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_job_window (tenant_id, job_id, window_time, attempt_no),
    KEY idx_job_state (tenant_id, job_id, state),
    KEY idx_job_history (tenant_id, job_id, id),
    KEY idx_dispatch (state, deleted, deadline_time),
    KEY idx_run (tenant_id, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 定时任务执行流水';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('Agent 任务触发方式', 'ai_job_trigger', 1, 1),
('Agent 任务执行状态', 'ai_job_execution_state', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_job_trigger' kind, '手动执行' title, 'MANUAL' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_job_trigger', '定时执行', 'SCHEDULE', 2, 'info'
    UNION ALL SELECT 'ai_job_trigger', '失败重试', 'RETRY', 3, 'warning'
    UNION ALL SELECT 'ai_job_execution_state', '排队中', 'QUEUED', 1, 'info'
    UNION ALL SELECT 'ai_job_execution_state', '执行中', 'RUNNING', 2, 'primary'
    UNION ALL SELECT 'ai_job_execution_state', '已完成', 'SUCCEEDED', 3, 'success'
    UNION ALL SELECT 'ai_job_execution_state', '失败', 'FAILED', 4, 'danger'
    UNION ALL SELECT 'ai_job_execution_state', '已取消', 'CANCELLED', 5, 'info'
    UNION ALL SELECT 'ai_job_execution_state', '已跳过', 'SKIPPED', 6, 'warning'
    UNION ALL SELECT 'ai_job_execution_state', '已转人工审批', 'WAITING_APPROVAL', 7, 'warning'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 3B BOT 汇报。无参数，选定已安装 3A+ 的业务库后手工执行。
-- 增加汇报规则、事件与站内投递记录、两类字典和三个操作权限。不会为旧岗位启用汇报或投递历史草稿。
CREATE TABLE IF NOT EXISTS ai_bot_report_rule (
    bot_id bigint NOT NULL COMMENT '岗位编号，一岗至多一条规则',
    tenant_id bigint NOT NULL COMMENT '业务租户',
    enabled tinyint NOT NULL DEFAULT 0 COMMENT '1 周期成功自动提审，0 关闭',
    reviewer_id bigint DEFAULT NULL COMMENT '指定审批人',
    recipient_id bigint DEFAULT NULL COMMENT '常规接收人',
    threshold int DEFAULT NULL COMMENT '首位积压达到此件数即升级，空表示不升级',
    escalation_id bigint DEFAULT NULL COMMENT '升级时替代常规接收人的用户',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (bot_id),
    KEY idx_rule_tenant (tenant_id, bot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 周期汇报规则';

-- 巡检尝试编号是稳定事件标识。审批命令和待办复用 ai_agent_operation、ai_agent_todo。
-- delivered_time 与命令完成在同一事务提交，接收箱仅显示已投递记录。正文只保存在原巡检记录。
CREATE TABLE IF NOT EXISTS ai_bot_report (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '站内汇报编号',
    tenant_id bigint NOT NULL COMMENT '业务租户',
    bot_id bigint NOT NULL COMMENT '岗位编号',
    execution_id bigint NOT NULL COMMENT '成功巡检事件编号',
    revision int NOT NULL COMMENT '产生事件时的岗位版本',
    event_type varchar(16) NOT NULL COMMENT '手动提交、周期完成或积压升级',
    owner_id bigint NOT NULL COMMENT '发起人，即岗位负责人',
    reviewer_id bigint NOT NULL COMMENT '指定审批人',
    recipient_id bigint NOT NULL COMMENT '实际接收人',
    draft_hash char(64) NOT NULL COMMENT '原草稿的 SHA-256 指纹',
    blocked tinyint NOT NULL DEFAULT 0 COMMENT '1 提审前授权或来源失效',
    approval_run_id bigint DEFAULT NULL COMMENT '独立的审批执行编号，未提审时为空',
    delivered_time datetime DEFAULT NULL COMMENT '首次投递时间，为空时对接收人不可见',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_recipient (tenant_id, execution_id, recipient_id),
    UNIQUE KEY uk_approval (tenant_id, approval_run_id),
    KEY idx_prepare (blocked, deleted, approval_run_id, id),
    KEY idx_outbox (tenant_id, owner_id, id),
    KEY idx_inbox (tenant_id, recipient_id, delivered_time, id),
    KEY idx_bot (tenant_id, bot_id),
    KEY idx_reviewer (tenant_id, reviewer_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='BOT 汇报业务事件与站内收件凭据';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('BOT 汇报事件', 'ai_bot_report_event', 1, 1),
('BOT 投递状态', 'ai_bot_report_state', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_bot_report_event' kind, '手动提审' title, 'MANUAL' val, 1 seq, 'info' style
    UNION ALL SELECT 'ai_bot_report_event', '周期汇报', 'SCHEDULE', 2, 'primary'
    UNION ALL SELECT 'ai_bot_report_event', '积压升级', 'ESCALATED', 3, 'warning'
    UNION ALL SELECT 'ai_bot_report_state', '准备提审', 'NEW', 1, 'info'
    UNION ALL SELECT 'ai_bot_report_state', '待审批', 'WAITING', 2, 'warning'
    UNION ALL SELECT 'ai_bot_report_state', '待投递', 'READY', 3, 'primary'
    UNION ALL SELECT 'ai_bot_report_state', '已投递', 'DONE', 4, 'success'
    UNION ALL SELECT 'ai_bot_report_state', '已驳回', 'REJECTED', 5, 'info'
    UNION ALL SELECT 'ai_bot_report_state', '未能提审', 'BLOCKED', 6, 'danger'
    UNION ALL SELECT 'ai_bot_report_state', '投递失败', 'FAILED', 7, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 不给租户套餐、普通角色或历史账号自动授权。编号冲突时不关联其他权限。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.id, d.title, p.id, d.seq, 2, d.code, 1, 1, 0, 0 FROM sys_menu p CROSS JOIN (
    SELECT 371 id, '提交汇报' title, 4 seq, 'ai:bot:report' code
    UNION ALL SELECT 372, '审批汇报', 5, 'ai:bot:approve'
    UNION ALL SELECT 373, '接收汇报', 6, 'ai:bot:receive'
) d WHERE p.id = 367 AND p.permission = 'ai:bot:query' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.code AND m.deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 367
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0 AND m.menu_type = 2 AND m.deleted = 0
  AND ((m.id = 371 AND m.permission = 'ai:bot:report') OR (m.id = 372 AND m.permission = 'ai:bot:approve')
    OR (m.id = 373 AND m.permission = 'ai:bot:receive'));

-- 4A 长期记忆。无参数，在已安装 AI 模块的业务库执行。新增记忆、个人开关、采纳历史和授权字典。
-- 旧账号默认关闭，不扫描或导入会话。重复执行保留已有偏好和权限，不给租户套餐或普通角色自动授权。
CREATE TABLE IF NOT EXISTS ai_memory (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '记忆编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '个人所有者或租户事实的首位发布者',
    scope_type varchar(16) NOT NULL COMMENT 'PERSONAL 个人偏好，TENANT 租户事实，创建后不可更改',
    keyword varchar(40) NOT NULL DEFAULT '' COMMENT '触发词，个人偏好可为空表示通用',
    content varchar(200) NOT NULL COMMENT '用户确认的纯文本，删除时擦除',
    source_run_id bigint DEFAULT NULL COMMENT '本人的成功 Agent 或团队运行，与来源回复互斥',
    source_reply_id bigint DEFAULT NULL COMMENT '本人已完成的普通对话回复主键，与来源运行互斥',
    expire_time datetime NOT NULL COMMENT '失效时间，到时停止召回',
    revision int NOT NULL DEFAULT 1 COMMENT '确认版本，每次纠错或删除递增',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_memory_personal (tenant_id, scope_type, user_id, deleted, update_time, id),
    KEY idx_memory_tenant (tenant_id, scope_type, deleted, update_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='已确认的长期记忆';

CREATE TABLE IF NOT EXISTS ai_memory_setting (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '设置编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '设置所属用户',
    is_enabled tinyint NOT NULL DEFAULT 0 COMMENT '1 允许在本租户的对话中使用，0 退出',
    revision int NOT NULL COMMENT '同意版本，重新开启不会复用退出前的运行授权',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_memory_user (tenant_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户按租户独立确认的长期记忆开关';

-- 采纳记录不保存内容、触发词、用户问题或模型输出。撤回后仍据此排除受记忆影响的短期历史。
CREATE TABLE IF NOT EXISTS ai_memory_audit (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '事件编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '确认、纠错、删除、开关或召回的本人',
    action_type varchar(16) NOT NULL COMMENT 'CONFIRM CORRECT REMOVE ENABLE DISABLE RECALL',
    memory_id bigint DEFAULT NULL COMMENT '记忆编号，开关变更为空',
    scope_type varchar(16) DEFAULT NULL COMMENT '条目作用域，开关变更为空',
    revision int DEFAULT NULL COMMENT '当次记忆版本',
    setting_revision int DEFAULT NULL COMMENT '当次开关版本',
    run_id bigint DEFAULT NULL COMMENT '确认来源或采用该记忆的 Agent 运行',
    reply_id bigint DEFAULT NULL COMMENT '偏好来源或采用记忆的普通对话回复主键',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_memory_history (tenant_id, user_id, id),
    KEY idx_memory_run (tenant_id, run_id, action_type),
    KEY idx_memory_reply (tenant_id, reply_id, action_type),
    KEY idx_memory_item (tenant_id, memory_id, revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='长期记忆采纳和使用记录';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('记忆范围', 'ai_memory_scope', 1, 1),
('记忆操作', 'ai_memory_action', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_memory_scope' kind, '个人偏好' title, 'PERSONAL' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_memory_scope', '租户事实', 'TENANT', 2, 'warning'
    UNION ALL SELECT 'ai_memory_action', '确认保存', 'CONFIRM', 1, 'success'
    UNION ALL SELECT 'ai_memory_action', '修正', 'CORRECT', 2, 'primary'
    UNION ALL SELECT 'ai_memory_action', '删除', 'REMOVE', 3, 'danger'
    UNION ALL SELECT 'ai_memory_action', '开启召回', 'ENABLE', 4, 'success'
    UNION ALL SELECT 'ai_memory_action', '关闭召回', 'DISABLE', 5, 'info'
    UNION ALL SELECT 'ai_memory_action', '对话采用', 'RECALL', 6, 'primary'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 入口位于智能对话内。仅为实际匹配的菜单授权，避免自定义编号冲突扩大可见范围。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.id, d.title, p.id, d.seq, 2, d.code, 1, 1, 0, 0 FROM sys_menu p CROSS JOIN (
    SELECT 374 id, '使用长期记忆' title, 6 seq, 'ai:memory:use' code
    UNION ALL SELECT 375, '发布租户事实', 7, 'ai:memory:publish'
) d WHERE p.id = 301 AND p.permission = 'ai:chat:list' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.code AND m.deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 301
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0 AND m.menu_type = 2 AND m.deleted = 0
  AND ((m.id = 374 AND m.permission = 'ai:memory:use') OR (m.id = 375 AND m.permission = 'ai:memory:publish'));

-- 4B 经验复用。无参数，在已安装 AI 模块的业务库执行。新增候选表、状态与驳回字典、验收和审阅权限。
-- 不扫描历史运行，不创建技能或修改绑定。重复执行保留原候选，仅给既有超级管理员角色关联准确匹配的按钮。
CREATE TABLE IF NOT EXISTS ai_experience (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '候选编号',
    tenant_id bigint NOT NULL COMMENT '原运行和私有技能的业务租户',
    run_id bigint NOT NULL COMMENT '本人已验收的交互运行',
    user_id bigint NOT NULL COMMENT '原运行发起人，亦为提交人',
    title varchar(80) NOT NULL COMMENT '由白名单步骤归纳的候选名称',
    description varchar(240) NOT NULL COMMENT '适用场景，不含原问题',
    instructions varchar(800) NOT NULL COMMENT '验收时确认的通用方法，不含执行载荷',
    fingerprint char(64) NOT NULL COMMENT '来源与方法的 SHA-256 指纹',
    state varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 待审阅，ADOPTED 已采纳，REJECTED 已驳回，WITHDRAWN 已撤回',
    reason varchar(24) DEFAULT NULL COMMENT '驳回原因编码，字典 ai_experience_reason',
    reviewer_id bigint DEFAULT NULL COMMENT '采纳或驳回的审阅人',
    skill_id bigint DEFAULT NULL COMMENT '采纳后关联的本租户技能',
    skill_code varchar(48) DEFAULT NULL COMMENT '采纳时确定的技能编码',
    draft_hash char(64) DEFAULT NULL COMMENT '初始工作稿指纹，后续修改不覆盖',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '最后处理人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '本人验收并提交时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后一次处理时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，终态保留原来源唯一性',
    PRIMARY KEY (id),
    UNIQUE KEY uk_experience_run (tenant_id, run_id),
    UNIQUE KEY uk_experience_skill (tenant_id, skill_id),
    KEY idx_experience_queue (tenant_id, state, id),
    KEY idx_experience_tenant (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='已验收运行的脱敏经验及私有技能来源';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system) VALUES
('经验候选状态', 'ai_experience_state', 1, 1),
('经验驳回原因', 'ai_experience_reason', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_experience_state' kind, '待审阅' title, 'PENDING' val, 1 seq, 'warning' style
    UNION ALL SELECT 'ai_experience_state', '已采纳', 'ADOPTED', 2, 'success'
    UNION ALL SELECT 'ai_experience_state', '已驳回', 'REJECTED', 3, 'danger'
    UNION ALL SELECT 'ai_experience_state', '已撤回', 'WITHDRAWN', 4, 'info'
    UNION ALL SELECT 'ai_experience_reason', '已有同类技能', 'DUPLICATE', 1, 'info'
    UNION ALL SELECT 'ai_experience_reason', '仅适用于个别情况', 'TOO_SPECIFIC', 2, 'info'
    UNION ALL SELECT 'ai_experience_reason', '方法依据不足', 'INSUFFICIENT', 3, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 提交入口在运行历史，审阅入口在租户技能。校验父菜单路径，避免误挂到同权限的 Agent 管理。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.id, d.title, p.id, d.seq, 2, d.code, 1, 1, 0, 0 FROM sys_menu p INNER JOIN (
    SELECT 376 id, '验收并提交经验' title, 334 parent_id, '/ai/agent/run' route, 'ai:agent:list' perm, 2 seq, 'ai:experience:submit' code
    UNION ALL SELECT 377, '审阅租户经验', 357, '/ai/tenant-skill', 'ai:tenant-skill:query', 7, 'ai:experience:review'
) d ON p.id = d.parent_id AND p.route_path = d.route AND p.permission = d.perm
WHERE p.menu_type = 1 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.code AND m.deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.menu_type = 2 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.menu_type = 1 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND ((p.id = 334 AND p.route_path = '/ai/agent/run' AND p.permission = 'ai:agent:list'
        AND m.id = 376 AND m.permission = 'ai:experience:submit')
    OR (p.id = 357 AND p.route_path = '/ai/tenant-skill' AND p.permission = 'ai:tenant-skill:query'
        AND m.id = 377 AND m.permission = 'ai:experience:review'));

-- 5A-1 应用中心。无参数，在已安装 AI 模块的当前库手工执行，可重复运行。
-- 创建个人应用偏好表、应用分类字典和入口。只为内置平台角色登记新菜单，不调整业务操作和套餐授权。
CREATE TABLE IF NOT EXISTS ai_application_preference (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '偏好编号',
    tenant_id bigint NOT NULL COMMENT '操作租户编号',
    user_id bigint NOT NULL COMMENT '登录用户编号',
    app_key varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '入口类型和稳定标识',
    favorite_time datetime(6) DEFAULT NULL COMMENT '收藏时间，空表示未收藏',
    visit_time datetime(6) DEFAULT NULL COMMENT '最近成功进入时间，空表示尚未进入',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，取消收藏只清空收藏时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_user_app (tenant_id, user_id, app_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='应用中心个人收藏及最近使用';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('AI 应用分类', 'ai_application_category', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_application_category', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '智能体' title, 'AGENT' val, 1 seq, 'primary' style
    UNION ALL SELECT '智能员工', 'BOT', 2, 'success'
    UNION ALL SELECT '业务应用', 'BUSINESS', 3, 'warning'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = 'ai_application_category' AND e.dict_value = d.val AND e.deleted = 0
);

-- 保留原分组和默认对话入口。预留编号被其他菜单占用时自动分配，不复用冲突的路由或权限。
INSERT INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT IF(EXISTS(SELECT 1 FROM sys_menu WHERE id = 385), NULL, 385), '应用中心', p.id, '/ai/application',
       '/views/ai/application/index', 'Grid', 0, 1, 'ai:application:query', 1, 1, 0, 0
FROM sys_menu p WHERE p.id = 300 AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE route_path = '/ai/application' OR permission = 'ai:application:query');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 300 AND m.menu_type = 1 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND m.route_path = '/ai/application' AND m.permission = 'ai:application:query'
  AND m.component_path = '/views/ai/application/index';

-- 5A-2 统一任务中心。无参数，在已升级 5A-1 的当前业务库执行，可重复运行。
-- 为业务运行增加可空所属任务编号及查询索引，登记来源和状态字典、菜单与内置平台角色授权。
-- 不修改历史运行归属，既有的失败关联仍使用 ai_agent_task.run_id，不能按时间或名称推断。
SET @center_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND COLUMN_NAME='parent_task_id'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN parent_task_id BIGINT DEFAULT NULL COMMENT ''所属业务长任务编号，独立运行和调度运行为空'' AFTER conversation_id');
PREPARE center_stmt FROM @center_ddl;
EXECUTE center_stmt;
DEALLOCATE PREPARE center_stmt;

SET @center_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND INDEX_NAME='idx_parent_task'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD INDEX idx_parent_task (tenant_id, parent_task_id, user_id, id)');
PREPARE center_stmt FROM @center_ddl;
EXECUTE center_stmt;
DEALLOCATE PREPARE center_stmt;

SET @center_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_task' AND INDEX_NAME='idx_task_run'), 'SELECT 1',
    'ALTER TABLE ai_agent_task ADD INDEX idx_task_run (tenant_id, run_id, user_id)');
PREPARE center_stmt FROM @center_ddl;
EXECUTE center_stmt;
DEALLOCATE PREPARE center_stmt;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('AI 任务来源', 'ai_task_source', 1, 1), ('AI 任务状态', 'ai_task_state', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_task_source' kind, '业务任务' title, 'TASK' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_task_source', 'BOT 巡检', 'BOT', 2, 'success'
    UNION ALL SELECT 'ai_task_source', '定时任务', 'JOB', 3, 'warning'
    UNION ALL SELECT 'ai_task_source', '智能体运行', 'AGENT', 4, 'primary'
    UNION ALL SELECT 'ai_task_source', '团队运行', 'TEAM', 5, 'primary'
    UNION ALL SELECT 'ai_task_source', '人工待办', 'TODO', 6, 'warning'
    UNION ALL SELECT 'ai_task_state', '排队中', 'QUEUED', 1, 'info'
    UNION ALL SELECT 'ai_task_state', '执行中', 'RUNNING', 2, 'primary'
    UNION ALL SELECT 'ai_task_state', '待审批', 'WAITING_APPROVAL', 3, 'warning'
    UNION ALL SELECT 'ai_task_state', '已完成', 'SUCCEEDED', 4, 'success'
    UNION ALL SELECT 'ai_task_state', '执行失败', 'FAILED', 5, 'danger'
    UNION ALL SELECT 'ai_task_state', '结果校验失败', 'INVALID_OUTPUT', 6, 'danger'
    UNION ALL SELECT 'ai_task_state', '已取消', 'CANCELLED', 7, 'info'
    UNION ALL SELECT 'ai_task_state', '已跳过', 'SKIPPED', 8, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 编号被占用时自动分配，不改变租户套餐、普通角色或同名自定义菜单。
INSERT INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT IF(EXISTS(SELECT 1 FROM sys_menu WHERE id = 386), NULL, 386), '任务中心', p.id, '/ai/task-center',
       '/views/ai/task-center/index', 'List', 0, 1, 'ai:task-center:query', 1, 1, 0, 0
FROM sys_menu p WHERE p.id = 300 AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE route_path = '/ai/task-center' OR permission = 'ai:task-center:query');

-- 仅将默认应用中心排在新入口前，保留自定义排序和智能对话的默认首页。
UPDATE sys_menu a JOIN sys_menu t ON t.parent_id = a.parent_id AND t.route_path = '/ai/task-center'
    AND t.permission = 'ai:task-center:query' AND t.component_path = '/views/ai/task-center/index' AND t.deleted = 0
SET a.sort_order = -1
WHERE a.parent_id = 300 AND a.route_path = '/ai/application' AND a.permission = 'ai:application:query'
  AND a.component_path = '/views/ai/application/index' AND a.sort_order = 0 AND a.deleted = 0;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 300 AND m.menu_type = 1 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND m.route_path = '/ai/task-center' AND m.permission = 'ai:task-center:query'
  AND m.component_path = '/views/ai/task-center/index';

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

-- 5B-1 AI 评测中心。无参数，在已完成 5A-3 的当前业务库执行，需具备建表、字典与菜单数据写入权限。
-- 新增三张租户表、五类字典及运行监控下的评测中心。可重复执行，不修改模型、技能和线上 Agent 绑定。
CREATE TABLE IF NOT EXISTS ai_evaluation_set (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL COMMENT '所属租户',
    series_key VARCHAR(36) NOT NULL COMMENT '同一评测集各版本的稳定编号',
    revision INT NOT NULL COMMENT '修订号，从一开始只追加',
    name VARCHAR(80) NOT NULL COMMENT '评测集名称',
    scenario VARCHAR(24) NOT NULL COMMENT '业务 Agent 声明的稳定评测场景编码',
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
    released_agent_id BIGINT DEFAULT NULL COMMENT '仅现行正式版占用，每个租户和 Agent 的每个因素限一版',
    previous_release_id BIGINT DEFAULT NULL COMMENT '被替代的同因素正式批次，撤回时恢复',
    release_guidance MEDIUMTEXT DEFAULT NULL COMMENT '正式版累计附加指导，不含平台指令',
    release_by BIGINT DEFAULT NULL COMMENT '正式发布人',
    release_time DATETIME DEFAULT NULL COMMENT '正式发布时间',
    release_note VARCHAR(300) DEFAULT NULL COMMENT '正式发布依据',
    pilot_metrics TEXT DEFAULT NULL COMMENT '结束试点时的真实运行统计快照，历史批次可为空',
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
    UNIQUE KEY uk_eval_release (tenant_id,released_agent_id,factor),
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
    judge_json TEXT DEFAULT NULL COMMENT 'AI 裁判参考分、理由与模型摘要，不参与试点门槛',
    judge_until DATETIME DEFAULT NULL COMMENT '单条裁判调用占用截止时间',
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
    ('AI 评测对照项','ai_evaluation_factor',1,1),
    ('AI 评测试点','ai_evaluation_pilot',1,1),
    ('AI 评测自动判定','ai_evaluation_outcome',1,1),
    ('AI 评测人工结论','ai_evaluation_verdict',1,1),
    ('AI 评测分组','ai_evaluation_side',1,1);
INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,dict_sort,list_class,status)
SELECT d.kind,d.title,d.val,d.seq,d.style,1 FROM (
    SELECT 'ai_evaluation_factor' kind, '决策模型' title, 'MODEL' val, 1 seq, 'primary' style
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

-- 5B-1.2 租户正式发布与撤回。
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

-- 4B+ 经验复用增强。无参数，在已安装 4B 和 5B-2 的业务库执行。
-- 新增个人方法、贡献授权、平台副本、权限和字典。允许多个候选合并为同一工作稿，不导出既有候选或修改技能绑定。
CREATE TABLE IF NOT EXISTS ai_personal_method (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '个人方法编号',
    tenant_id bigint NOT NULL COMMENT '当前租户',
    user_id bigint NOT NULL COMMENT '仅限本人管理和使用',
    run_id bigint NOT NULL COMMENT '本人来源运行',
    title varchar(80) NOT NULL COMMENT '方法名称',
    description varchar(240) NOT NULL COMMENT '适用场景',
    instructions varchar(800) NOT NULL COMMENT '已确认的白名单步骤',
    fingerprint char(64) NOT NULL COMMENT '来源和确认内容指纹',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '保存时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '删除时置为本行编号，可再次保存',
    PRIMARY KEY (id),
    UNIQUE KEY uk_method_source (tenant_id, user_id, run_id, deleted),
    KEY idx_method_owner (tenant_id, user_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本人按需使用的操作方法';

CREATE TABLE IF NOT EXISTS ai_experience_contribution (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '租户内贡献申请编号',
    tenant_id bigint NOT NULL COMMENT '授权租户',
    user_id bigint NOT NULL COMMENT '本人主动申请，独立于首次分享',
    candidate_id bigint NOT NULL COMMENT '已采纳的原候选，每份只可申请一次',
    fingerprint char(64) NOT NULL COMMENT '本人另行确认的候选指纹',
    state varchar(24) NOT NULL COMMENT '授权状态，字典 ai_contribution_state',
    reviewer_id bigint DEFAULT NULL COMMENT '租户授权人',
    copy_id bigint DEFAULT NULL COMMENT '仅授权通过后单向关联平台副本',
    batch_id bigint DEFAULT NULL COMMENT '授权时核对的本租户评测批次',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '本人另行同意时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后处理时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，终态保留防重放',
    PRIMARY KEY (id),
    UNIQUE KEY uk_contribution_candidate (tenant_id, candidate_id),
    KEY idx_contribution_review (tenant_id, deleted, state, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户内经验贡献授权凭证';

CREATE TABLE IF NOT EXISTS ai_experience_copy (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '独立的平台副本编号',
    title varchar(80) NOT NULL COMMENT '通用方法名称',
    description varchar(240) NOT NULL COMMENT '通用适用场景',
    instructions varchar(800) NOT NULL COMMENT '重新生成的白名单步骤',
    fingerprint char(64) NOT NULL COMMENT '通用内容及匿名评测摘要指纹',
    samples int NOT NULL COMMENT '成对评测样本数',
    base_pass int NOT NULL COMMENT '基准自动通过数',
    candidate_pass int NOT NULL COMMENT '候选自动通过数',
    salt char(36) NOT NULL COMMENT '每份副本独立的回避校验随机值',
    author_guard char(64) NOT NULL COMMENT '贡献者回避校验值，仅供审阅鉴权',
    approver_guard char(64) NOT NULL COMMENT '租户授权人回避校验值，仅供审阅鉴权',
    state varchar(24) NOT NULL COMMENT '平台审阅状态，字典 ai_contribution_state',
    reviewer_id bigint DEFAULT NULL COMMENT '平台审阅人',
    skill_id bigint DEFAULT NULL COMMENT '平台工作稿编号',
    skill_code varchar(48) DEFAULT NULL COMMENT '平台技能编码',
    draft_hash char(64) DEFAULT NULL COMMENT '平台初始工作稿指纹',
    create_by bigint DEFAULT NULL COMMENT '系统生成，禁止写入租户身份',
    update_by bigint DEFAULT NULL COMMENT '平台处理人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '副本生成时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后处理时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    KEY idx_copy_review (deleted, state, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='仅含已授权通用方法和匿名评测计数的平台副本';

-- 既有来源唯一约束保留，合并时两份独立审阅记录可指向同一技能。
SET @experience_index = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'ai_experience' AND index_name = 'uk_experience_skill'),
    'ALTER TABLE ai_experience DROP INDEX uk_experience_skill, ADD INDEX idx_experience_skill (tenant_id, skill_id)',
    'SELECT 1');
PREPARE experience_change FROM @experience_index;
EXECUTE experience_change;
DEALLOCATE PREPARE experience_change;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('经验贡献状态', 'ai_contribution_state', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_contribution_state', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '待租户授权' title, 'REQUESTED' val, 1 seq, 'warning' style
    UNION ALL SELECT '本人已撤回', 'WITHDRAWN', 2, 'info'
    UNION ALL SELECT '租户已拒绝', 'DENIED', 3, 'danger'
    UNION ALL SELECT '租户已授权', 'AUTHORIZED', 4, 'success'
    UNION ALL SELECT '待平台审阅', 'PENDING', 5, 'warning'
    UNION ALL SELECT '平台已驳回', 'REJECTED', 6, 'danger'
    UNION ALL SELECT '已转平台工作稿', 'ADOPTED', 7, 'success'
) d WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data e
    WHERE e.dict_type = 'ai_contribution_state' AND e.dict_value = d.val AND e.deleted = 0);

-- 仅向原菜单增加按钮。不扩展租户套餐，超级管理员角色仍需通过服务端的身份及本人回避检查。
INSERT INTO sys_menu (menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT d.title, p.id, d.seq, 2, d.perm, 1, 1, 0, 0 FROM sys_menu p INNER JOIN (
    SELECT 334 pid, '/ai/agent/run' route, 'ai:agent:list' parent_perm, 'AI 辅助提炼' title, 3 seq, 'ai:experience:assist' perm
    UNION ALL SELECT 334, '/ai/agent/run', 'ai:agent:list', '申请贡献通用方法', 4, 'ai:experience:contribute'
    UNION ALL SELECT 357, '/ai/tenant-skill', 'ai:tenant-skill:query', '授权经验贡献', 8, 'ai:experience:authorize'
    UNION ALL SELECT 350, '/ai/skill', 'ai:skill:query', '审阅平台经验', 8, 'ai:experience:platform'
) d ON p.id = d.pid AND p.route_path = d.route AND p.permission = d.parent_perm
WHERE p.menu_type = 1 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = d.perm AND m.deleted = 0);
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.menu_type = 2 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.menu_type = 1 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND ((p.id = 334 AND p.route_path = '/ai/agent/run' AND p.permission = 'ai:agent:list'
        AND m.permission IN ('ai:experience:assist','ai:experience:contribute'))
    OR (p.id = 357 AND p.route_path = '/ai/tenant-skill' AND p.permission = 'ai:tenant-skill:query'
        AND m.permission = 'ai:experience:authorize')
    OR (p.id = 350 AND p.route_path = '/ai/skill' AND p.permission = 'ai:skill:query'
        AND m.permission = 'ai:experience:platform'));

-- 6A 个人智能助手。无参数，在已安装 4B+ 的业务库执行。新增个人设置、单轮方法引用和独立菜单。
-- 不导入历史、不自动开启记忆、不修改模型、技能、任务或租户套餐。重复运行保留原有设置。
CREATE TABLE IF NOT EXISTS ai_assistant_setting (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '个人设置编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '本人账号',
    target_key varchar(40) DEFAULT NULL COMMENT '默认对话目标，类型与稳定主键组合，空值表示沿用系统默认',
    revision int NOT NULL DEFAULT 1 COMMENT '设置版本，首次写入为 1',
    method_epoch int NOT NULL DEFAULT 0 COMMENT '重置时递增，使之前选用的个人方法失效',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次设置时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近设置时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记，重置只清除配置',
    PRIMARY KEY (id),
    UNIQUE KEY uk_assistant_owner (tenant_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本人在当前租户的对话默认目标和重置版本';

CREATE TABLE IF NOT EXISTS ai_assistant_method_use (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '本轮个人方法引用编号',
    tenant_id bigint NOT NULL COMMENT '当前业务租户',
    user_id bigint NOT NULL COMMENT '选用人，必须为方法所有者及对话发起人',
    method_id bigint NOT NULL COMMENT '本轮选中的个人方法，不复制正文',
    method_epoch int NOT NULL COMMENT '选用时的重置版本',
    run_id bigint DEFAULT NULL COMMENT '交互运行编号，与普通回复二选一',
    reply_id bigint DEFAULT NULL COMMENT '普通回复主键，与运行二选一',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '选用时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '保留引用坐标，用于隔离后续对话历史',
    PRIMARY KEY (id),
    UNIQUE KEY uk_assistant_run (tenant_id, run_id),
    UNIQUE KEY uk_assistant_reply (tenant_id, reply_id),
    CONSTRAINT chk_assistant_turn CHECK ((run_id IS NULL) <> (reply_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='仅限交互对话的单轮个人方法引用';

-- 直接入口复用对话、应用、任务和记忆的原有权限，不授予额外业务能力。
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '个人助手', p.id, '/ai/assistant', '/views/ai/assistant/index', 'UserFilled', -2, 1,
       'ai:assistant:query', 1, 1, 0, 0
FROM sys_menu p WHERE p.id = 300 AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE route_path = '/ai/assistant' OR permission = 'ai:assistant:query');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 300 AND m.menu_type = 1 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND m.route_path = '/ai/assistant' AND m.permission = 'ai:assistant:query'
  AND m.component_path = '/views/ai/assistant/index';

-- 6B 只读 MCP 回执试点。无参数，在完成 6A 的业务库执行；新增租户开关、调用审计、结果字典及菜单。
-- 可重复执行。无默认接入，不保存地址、凭据、查询参数和响应，不变更套餐或现有工具授权。
CREATE TABLE IF NOT EXISTS ai_mcp_setting (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '登记编号',
    tenant_id bigint NOT NULL COMMENT '操作租户',
    service_code varchar(32) DEFAULT NULL COMMENT '服务端登记的回执服务编码，空表示关闭',
    binding_hash char(64) DEFAULT NULL COMMENT '租户、服务、地址和回调编号的绑定指纹',
    revision int NOT NULL DEFAULT 1 COMMENT '租户每次修改递增',
    window_start datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '当前限流窗口开始时间',
    call_count int NOT NULL DEFAULT 0 COMMENT '本窗口已受理查询数',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次设置时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_setting_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户只读 MCP 回执服务登记及调用窗口';

CREATE TABLE IF NOT EXISTS ai_mcp_call (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '调用审计编号',
    tenant_id bigint NOT NULL COMMENT '操作租户',
    user_id bigint NOT NULL COMMENT '当前操作人',
    request_key char(36) NOT NULL COMMENT '单次调用随机编号',
    tool_code varchar(64) NOT NULL COMMENT '本地工具编码',
    service_code varchar(32) DEFAULT NULL COMMENT '租户登记的服务编码',
    result_code varchar(24) NOT NULL COMMENT '结果分类 ai_mcp_result',
    elapsed_ms int DEFAULT NULL COMMENT '本次查询耗时毫秒',
    create_by bigint DEFAULT NULL COMMENT '创建人',
    update_by bigint DEFAULT NULL COMMENT '修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '查询时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_request (tenant_id, request_key),
    KEY idx_mcp_recent (tenant_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MCP 只读查询最小审计';

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('MCP 调用结果', 'ai_mcp_result', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_mcp_result', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '待确认' title, 'PENDING' val, 1 seq, 'info' style
    UNION ALL SELECT '已取得回执', 'SUCCESS', 2, 'success'
    UNION ALL SELECT '暂无回执', 'NOT_FOUND', 3, 'info'
    UNION ALL SELECT '接入已关闭', 'DISABLED', 4, 'info'
    UNION ALL SELECT '超出授权', 'DENIED', 5, 'warning'
    UNION ALL SELECT '已限流', 'LIMITED', 6, 'warning'
    UNION ALL SELECT '凭据不可用', 'CREDENTIAL', 7, 'danger'
    UNION ALL SELECT '查询超时', 'TIMEOUT', 8, 'danger'
    UNION ALL SELECT '响应过大', 'TOO_LARGE', 9, 'danger'
    UNION ALL SELECT '响应不符合约定', 'INVALID', 10, 'danger'
    UNION ALL SELECT '服务不可用', 'UNAVAILABLE', 11, 'danger'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type='ai_mcp_result' AND e.dict_value=d.val AND e.deleted=0
);

-- 按实际路径查找唯一的标准目录，避开旧库编号冲突。仅内置平台角色获得新增权限。
SET @mcp_parent = (SELECT MIN(g.id) FROM sys_menu g JOIN sys_menu root ON root.id=g.parent_id
    WHERE root.id=300 AND root.route_path='/ai' AND root.deleted=0 AND g.route_path='/ai/automation'
      AND g.menu_type=0 AND g.component_path='Layout' AND g.deleted=0 HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT 'MCP 工具',@mcp_parent,'/ai/mcp','/views/ai/mcp/index','Connection',5,1,'ai:mcp:query',1,1,0,0
FROM DUAL WHERE @mcp_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE route_path='/ai/mcp' OR permission='ai:mcp:query');
SET @mcp_menu = (SELECT MIN(id) FROM sys_menu WHERE parent_id=@mcp_parent AND deleted=0 AND menu_type=1
    AND component_path='/views/ai/mcp/index' AND route_path='/ai/mcp' AND permission='ai:mcp:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@mcp_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '管理 MCP 接入' title, 'ai:mcp:manage' perm, 1 seq
    UNION ALL SELECT '查询外部处理回执', 'ai:mcp:use', 2
) d WHERE @mcp_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id,menu_id)
SELECT r.id,m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND @mcp_menu IS NOT NULL
  AND (m.id IN (@mcp_parent,@mcp_menu) OR (m.parent_id=@mcp_menu AND m.menu_type=2
       AND m.permission IN ('ai:mcp:manage','ai:mcp:use')));

-- 6B+ MCP 服务管理增强。无参数，在已完成 6B 的业务库运行。新增租户服务表、登记和汇总查询权限和调用类型字典，更新默认成功标签。
-- 不导入已有部署地址或令牌，不自动创建、授权、启用或探测服务。重复执行保留数据和套餐。
CREATE TABLE IF NOT EXISTS ai_mcp_service (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '服务编号',
    tenant_id bigint NOT NULL COMMENT '所属租户',
    service_code varchar(32) NOT NULL COMMENT '租户内唯一且不可修改的编码',
    display_name varchar(64) NOT NULL COMMENT '租户自定义名称',
    endpoint varchar(512) NOT NULL COMMENT '已登记的 HTTPS 地址，仅登记人员可查看',
    callback_id bigint DEFAULT NULL COMMENT '流程回执对应的回调订阅编号，汇总服务可不填',
    credential_cipher text DEFAULT NULL COMMENT '与租户、编码、地址及订阅绑定的加密凭据，删除时清除',
    catalog_json text DEFAULT NULL COMMENT '最近一次成功发现的工具名、约定指纹与本地判断，空表示未测试',
    grants_json varchar(512) NOT NULL DEFAULT '[]' COMMENT '本次登记明确授权的工具名',
    checked_at datetime DEFAULT NULL COMMENT '最近成功发现时间，修改后清空',
    revision int NOT NULL DEFAULT 1 COMMENT '编辑、发现、授权和删除的并发版本',
    create_by bigint DEFAULT NULL COMMENT '登记人',
    update_by bigint DEFAULT NULL COMMENT '更新人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近修改时间',
    deleted bigint NOT NULL DEFAULT 0 COMMENT '有效为 0，删除后置为本行编号',
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_service_code (tenant_id, service_code, deleted),
    KEY idx_mcp_service_list (tenant_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户在线登记的 MCP 服务和只读工具授权';

-- 只给标准 MCP 工具菜单添加独立按钮权限，不给现有接入管理员扩大出站和读取范围。
SET @mcp_service_menu = (SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu p ON p.id=g.parent_id AND p.id=300 AND p.route_path='/ai' AND p.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.component_path='/views/ai/mcp/index'
      AND m.route_path='/ai/mcp' AND m.permission='ai:mcp:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@mcp_service_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '登记与测试 MCP 服务' title, 'ai:mcp:register' perm, 3 seq
    UNION ALL SELECT '查询 MCP 业务汇总', 'ai:mcp:report', 4
) d WHERE @mcp_service_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND m.parent_id=@mcp_service_menu
  AND m.menu_type=2 AND m.permission IN ('ai:mcp:register','ai:mcp:report');

-- 测试和汇总也使用 SUCCESS，保留用户自行调整的字典标签。
UPDATE sys_dict_data SET dict_label='调用成功'
WHERE dict_type='ai_mcp_result' AND dict_value='SUCCESS' AND dict_label='已取得回执' AND deleted=0;

-- 只翻译本地定义的四类调用，不使用接收方提供的工具描述。
INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('MCP 调用类型', 'ai_mcp_tool', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_mcp_tool', d.title, d.val, d.seq, 'info', 1 FROM (
    SELECT '测试连接' title, 'MCP_DISCOVERY' val, 1 seq
    UNION ALL SELECT '流程回调处理回执', 'MCP_CALLBACK_RECEIPT', 2
    UNION ALL SELECT '订单积压', 'order_backlog_summary', 3
    UNION ALL SELECT '库存预警', 'inventory_alert_summary', 4
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type='ai_mcp_tool' AND e.dict_value=d.val AND e.deleted=0
);

-- 6C 通用 MCP 工具与 Agent 集成。无参数，完成 6B+ 后执行。需要 ALTER 权限。增加审计工具名、试查和对话调用权限及字典。
-- 不修改服务记录、Agent 白名单、租户套餐及普通角色。重复执行保留已有授权和字典。
SET @mcp_agent_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='remote_tool'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN remote_tool VARCHAR(128) DEFAULT NULL COMMENT ''动态查询的已授权工具名，不含参数或返回值'' AFTER tool_code');
PREPARE mcp_agent_stmt FROM @mcp_agent_ddl;
EXECUTE mcp_agent_stmt;
DEALLOCATE PREPARE mcp_agent_stmt;

SET @mcp_agent_menu = (SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu p ON p.id=g.parent_id AND p.id=300 AND p.route_path='/ai' AND p.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.component_path='/views/ai/mcp/index'
      AND m.route_path='/ai/mcp' AND m.permission='ai:mcp:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT d.title,@mcp_agent_menu,'','','',d.seq,2,d.perm,1,1,0,0 FROM (
    SELECT '试查 MCP 工具' title, 'ai:mcp:debug' perm, 5 seq
    UNION ALL SELECT '在 Agent 中调用 MCP 工具', 'ai:mcp:invoke', 6
) d WHERE @mcp_agent_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission=d.perm);
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND m.parent_id=@mcp_agent_menu
  AND m.menu_type=2 AND m.permission IN ('ai:mcp:debug','ai:mcp:invoke');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_mcp_tool' kind, '工具试查' title, 'MCP_TRIAL' val, 5 seq, 'info' style
    UNION ALL SELECT 'ai_mcp_tool', 'Agent 调用', 'MCP_AGENT', 6, 'info'
    UNION ALL SELECT 'ai_mcp_result', '域名解析受限', 'ADDRESS', 12, 'warning'
    UNION ALL SELECT 'ai_mcp_result', '远端查询失败', 'REMOTE_ERROR', 13, 'warning'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type=d.kind AND e.dict_value=d.val AND e.deleted=0
);

-- MCP 服务整轮超时及调用诊断。无参数，完成 6C 后执行，需要 ALTER 权限。
-- 只增加两个可空列，旧服务自动使用默认时限，重复执行保留自定义设置和历史审计。
SET @mcp_timeout_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='timeout_seconds'), 'SELECT 1',
    'ALTER TABLE ai_mcp_service ADD COLUMN timeout_seconds INT DEFAULT NULL COMMENT ''整轮调用时限（秒），空值跟随服务默认值''');
PREPARE mcp_timeout_stmt FROM @mcp_timeout_ddl;
EXECUTE mcp_timeout_stmt;
DEALLOCATE PREPARE mcp_timeout_stmt;

SET @mcp_timeout_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='timeout_detail'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN timeout_detail VARCHAR(128) DEFAULT NULL COMMENT ''本地生成的超时阶段与时限，不含报文''');
PREPARE mcp_timeout_stmt FROM @mcp_timeout_ddl;
EXECUTE mcp_timeout_stmt;
DEALLOCATE PREPARE mcp_timeout_stmt;

-- 6D+ GitHub 公开仓库免审批资格。无参数，完成 6D 后在目标库执行，需要 ALTER 权限。
-- 仅增加可空的已核验仓库编号。存量服务保持关闭，重复执行不覆盖租户选择。
SET @mcp_public_read_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='public_repository_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_service ADD COLUMN public_repository_id BIGINT DEFAULT NULL COMMENT ''已核验的 GitHub 公开仓库编号，空值禁止免审批''');
PREPARE mcp_public_read_stmt FROM @mcp_public_read_ddl;
EXECUTE mcp_public_read_stmt;
DEALLOCATE PREPARE mcp_public_read_stmt;

-- 6D++ MCP 仓库认证核验。无参数，完成 6D+ 后在目标库执行，需要 ALTER 权限。
-- 只新增逐服务复用令牌的许可开关。旧服务继续匿名，重复执行保留既有授权。
SET @mcp_verification_auth_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='is_verification_authenticated'), 'SELECT 1',
    'ALTER TABLE ai_mcp_service ADD COLUMN is_verification_authenticated TINYINT NOT NULL DEFAULT 0 COMMENT ''允许向受信仓库核验接口发送服务令牌，0 匿名，1 认证''');
PREPARE mcp_verification_auth_stmt FROM @mcp_verification_auth_ddl;
EXECUTE mcp_verification_auth_stmt;
DEALLOCATE PREPARE mcp_verification_auth_stmt;

-- 6E MCP 调用追踪。无参数，完成 6D++ 后在目标库执行，需要 ALTER 权限。
-- 仅扩展调用审计。旧记录保持空值，不根据用户和时间补猜运行，重复执行保留已有追踪。
SET @mcp_trace_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='run_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN run_id BIGINT DEFAULT NULL COMMENT ''独立 Agent 运行编号，其他来源及历史记录为空''');
PREPARE mcp_trace_stmt FROM @mcp_trace_ddl;
EXECUTE mcp_trace_stmt;
DEALLOCATE PREPARE mcp_trace_stmt;

SET @mcp_trace_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='trace_json'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN trace_json TEXT COMMENT ''本地阶段耗时与执行标志，不含报文、地址或凭据''');
PREPARE mcp_trace_stmt FROM @mcp_trace_ddl;
EXECUTE mcp_trace_stmt;
DEALLOCATE PREPARE mcp_trace_stmt;

SET @mcp_trace_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='idx_mcp_run'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD INDEX idx_mcp_run (tenant_id, deleted, run_id, id)');
PREPARE mcp_trace_stmt FROM @mcp_trace_ddl;
EXECUTE mcp_trace_stmt;
DEALLOCATE PREPARE mcp_trace_stmt;

-- 7B-1。无参数，在已完成 MCP 调用追踪的业务库执行。新增租户服务身份、调用归属及预算索引、按钮权限和调用来源。
-- 可重复执行，不创建身份、不授予外部工具、不修改旧岗位或历史调用。先升级数据库再更新应用。
CREATE TABLE IF NOT EXISTS ai_bot_identity (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '不可登录的 BOT 服务身份编号',
    tenant_id bigint NOT NULL COMMENT '归属租户',
    identity_name varchar(80) NOT NULL COMMENT '租户内唯一名称',
    enabled tinyint NOT NULL DEFAULT 0 COMMENT '是否允许服务身份调用，默认关闭',
    daily_limit int NOT NULL COMMENT '上海自然日内允许发起的 MCP 尝试次数',
    bindings_json text NOT NULL COMMENT '已确认的授权工具编码和服务版本，不含令牌或请求参数',
    revision int NOT NULL DEFAULT 1 COMMENT '授权版本，修改或停用后递增',
    create_by bigint NOT NULL COMMENT '配置创建人',
    update_by bigint NOT NULL COMMENT '最后修改人',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    deleted tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    PRIMARY KEY (id),
    UNIQUE KEY uk_bot_identity_name (tenant_id, identity_name),
    KEY idx_bot_identity_list (tenant_id, deleted, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='BOT 租户服务身份与独立 MCP 调用授权';

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='bot_identity_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN bot_identity_id BIGINT DEFAULT NULL COMMENT ''BOT 服务身份，其他来源为空''');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='bot_revision'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN bot_revision INT DEFAULT NULL COMMENT ''本次调用的身份授权版本''');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='budget_date'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN budget_date DATE DEFAULT NULL COMMENT ''BOT 准入时的上海预算日期''');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

SET @bot_identity_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='idx_mcp_bot_budget'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD INDEX idx_mcp_bot_budget (tenant_id, bot_identity_id, budget_date, deleted)');
PREPARE bot_identity_stmt FROM @bot_identity_ddl;
EXECUTE bot_identity_stmt;
DEALLOCATE PREPARE bot_identity_stmt;

-- 只挂到已识别的 BOT 页面，不向普通角色或租户套餐批量授予权限。
SET @bot_identity_menu = (SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu p ON p.id=g.parent_id AND p.id=300 AND p.route_path='/ai' AND p.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.component_path='/views/ai/bot/index'
      AND m.route_path='/ai/bot' AND m.permission='ai:bot:query' HAVING COUNT(*)=1);
INSERT INTO sys_menu (menu_name,parent_id,route_path,component_path,icon,sort_order,menu_type,permission,status,visible,is_external,is_cached)
SELECT '管理 BOT 服务身份',@bot_identity_menu,'','','',7,2,'ai:bot:identity',1,1,0,0
WHERE @bot_identity_menu IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot:identity');
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id,m.id FROM sys_role r JOIN sys_menu m ON m.deleted=0
WHERE r.id=1 AND r.role_code='SUPER_ADMIN' AND r.deleted=0 AND m.parent_id=@bot_identity_menu
  AND m.menu_type=2 AND m.permission='ai:bot:identity';

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_mcp_tool','BOT 调用','MCP_BOT',7,'info',1
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type='ai_mcp_tool' AND dict_value='MCP_BOT' AND deleted=0);

-- 7B-2 GitHub 项目巡检。无参数，仅在已完成 7B-1 的业务库执行，先升级数据库再部署全部节点。
-- 给岗位和执行尝试增加可空的服务身份快照，MCP 调用按尝试编号追溯。旧岗位不绑定身份，不启用周期。

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot' AND COLUMN_NAME='identity_id'), 'SELECT 1',
    'ALTER TABLE ai_bot ADD COLUMN identity_id BIGINT DEFAULT NULL COMMENT ''执行服务身份编号，流程巡检为空''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot' AND COLUMN_NAME='identity_revision'), 'SELECT 1',
    'ALTER TABLE ai_bot ADD COLUMN identity_revision INT DEFAULT NULL COMMENT ''已确认的服务身份版本''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot_execution' AND COLUMN_NAME='identity_id'), 'SELECT 1',
    'ALTER TABLE ai_bot_execution ADD COLUMN identity_id BIGINT DEFAULT NULL COMMENT ''执行服务身份编号，流程巡检为空''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot_execution' AND COLUMN_NAME='identity_revision'), 'SELECT 1',
    'ALTER TABLE ai_bot_execution ADD COLUMN identity_revision INT DEFAULT NULL COMMENT ''已确认的服务身份版本''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='bot_execution_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN bot_execution_id BIGINT DEFAULT NULL COMMENT ''对应的 BOT 巡检尝试，人工验证为空''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

-- 同一租户、同一尝试、同一工具至多调用一次。非巡检调用的尝试编号为空，保留原有请求编号去重规则。
SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='uk_mcp_bot_attempt'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD UNIQUE INDEX uk_mcp_bot_attempt (tenant_id, bot_execution_id, remote_tool)');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

-- 7B-2.1 AI 自动化中心。无参数，在已完成 AI 菜单分组和 7B-2 的当前业务库执行。
-- 只新增菜单、首次安装时的内置超级管理员入口和计划类型字典。保留原角色、套餐、调度与业务数据。
-- 路由、组件或权限冲突时不借用其他页面的授权。重复执行不会重新授予已撤销的入口。
SET @automation_parent = (
    SELECT MIN(g.id) FROM sys_menu g
    JOIN sys_menu root ON root.id=g.parent_id AND root.route_path='/ai' AND root.menu_type=0 AND root.deleted=0
    WHERE g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0 HAVING COUNT(*)=1
);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT 'AI 自动化中心', @automation_parent, '/ai/automation-center', '/views/ai/automation-center/index',
       'Timer', 0, 1, 'ai:automation:query', 1, 1, 0, 0
WHERE @automation_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE route_path='/ai/automation-center'
        OR component_path='/views/ai/automation-center/index' OR permission='ai:automation:query'
);
SET @automation_menu = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.id=@automation_menu AND m.deleted=0
WHERE r.deleted=0 AND r.id=1 AND r.role_code='SUPER_ADMIN' AND m.parent_id=@automation_parent
    AND m.permission='ai:automation:query' AND m.route_path='/ai/automation-center'
    AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.id AND rm.menu_id=m.id);

-- 调度状态复用 ai_bot_state 的 ACTIVE 和 PAUSED，仅将计划类型与执行流水来源区分。
INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('AI 自动化类型', 'ai_automation_kind', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_automation_kind', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '指令任务' title, 'AGENT' val, 1 seq, 'primary' style
    UNION ALL SELECT '团队任务', 'TEAM', 2, 'warning'
    UNION ALL SELECT 'BOT 巡检', 'BOT', 3, 'success'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.deleted=0 AND e.dict_type='ai_automation_kind' AND e.dict_value=d.val
);

-- 7B-2.2 租户自定义岗位模板。无参数，在已部署 7B-2.1 的当前业务库执行。
-- 新建空的租户草稿表及自动化中心的三个按钮。只为首次新增的按钮授权内置平台角色。
-- 不注册 Agent、不创建岗位、不变更租户套餐、现有角色授权或调度数据。重跑不会恢复已撤销的权限。
CREATE TABLE IF NOT EXISTS ai_bot_template_draft (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '独立草稿编号，不能用于执行',
    tenant_id BIGINT NOT NULL COMMENT '所属业务租户',
    template_name VARCHAR(80) NOT NULL COMMENT '租户内草稿名称',
    description VARCHAR(300) NOT NULL DEFAULT '' COMMENT '用途说明，空字符串表示未填写',
    source_code VARCHAR(50) NOT NULL COMMENT '提供只读数据的已部署模板编码',
    rules_json TEXT NOT NULL COMMENT '受控范围、分析要求和输出栏目，无凭据或调度参数',
    revision INT NOT NULL DEFAULT 1 COMMENT '编辑修订号，从1递增，与发布版本无关',
    create_by BIGINT DEFAULT NULL COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by BIGINT DEFAULT NULL COMMENT '最后修改人',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后修改时间',
    deleted BIGINT NOT NULL DEFAULT 0 COMMENT '0有效，删除时写入本行主键',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_template_name (tenant_id, template_name, deleted),
    KEY idx_draft_page (tenant_id, deleted, update_time, id),
    KEY idx_draft_source (tenant_id, source_code, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 租户岗位模板草稿';

-- 只挂在唯一的正式入口下。已有同权限码的按钮不重绑、不重新授予。
SET @draft_parent = (
    SELECT MIN(m.id) FROM sys_menu m
    JOIN sys_menu g ON g.id=m.parent_id AND g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0
    JOIN sys_menu root ON root.id=g.parent_id AND root.route_path='/ai' AND root.menu_type=0 AND root.deleted=0
    WHERE m.deleted=0 AND m.menu_type=1 AND m.route_path='/ai/automation-center'
      AND m.component_path='/views/ai/automation-center/index' AND m.permission='ai:automation:query'
    HAVING COUNT(*)=1
);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '查看岗位模板草稿', @draft_parent, '', '', '', 1, 2, 'ai:bot-template:query', 1, 1, 0, 0
WHERE @draft_parent IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot-template:query');
SET @draft_query = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '新建和编辑岗位模板草稿', @draft_parent, '', '', '', 2, 2, 'ai:bot-template:edit', 1, 1, 0, 0
WHERE @draft_parent IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot-template:edit');
SET @draft_edit = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT '删除岗位模板草稿', @draft_parent, '', '', '', 3, 2, 'ai:bot-template:delete', 1, 1, 0, 0
WHERE @draft_parent IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission='ai:bot-template:delete');
SET @draft_delete = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.id IN (@draft_query, @draft_edit, @draft_delete)
WHERE r.deleted=0 AND r.id=1 AND r.role_code='SUPER_ADMIN' AND m.parent_id=@draft_parent
  AND m.menu_type=2 AND m.deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.id AND rm.menu_id=m.id);
